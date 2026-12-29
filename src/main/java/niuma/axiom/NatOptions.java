package niuma.axiom;

import java.util.*;
import java.util.function.Consumer;
import static imgui.moulberry92.ImGui.*;
import static niuma.axiom.ParallelApi.*;
import static niuma.axiom.SmoothSettings.require;


/** The smooth tool owns one of these. All registry validation happens on the client
 * before replacing the current controls, invalidating a stroke or cancelling a draft. */
final class NatOptions {
    private record Checked(NatFRegistry registry,NatBSettings rules) {}
    private static Checked check(SmoothSettings s,Options o) {
        require(!o.fragments().containsKey(Slot.H),"渐变设置只能载入状态渐变工具");
        NatASettings.parse(o.get(Slot.A),s.radius);
        NatCIterations.NatCOptions.parse(o.get(Slot.C));
        var mode=o.get(Slot.D);
        require(mode.equals(NatDPanel.BRUSH)||mode.equals(NatDPanel.SELECTION),"应用范围仅支持笔刷或选区");
        var registry=new NatFRegistry(s);
        var rules=NatEngine.plan(registry,s,o);
        var display=NatGLayer.Display.parse(o.get(Slot.G));
        require(display.key()==null||NatGLayer.resolve(rules.keys(),display.key())!=null,
                "诊断属性或绑定组已失效，请先关闭诊断或改选属性");
        return new Checked(registry,rules);
    }

    static void validate(SmoothSettings s){check(s,s.options);}

    private final NatASettings neighborhood=new NatASettings();
    private final NatCIterations rounds=new NatCIterations();
    private NatDPanel area;
    private NatFSettings bindings;
    private NatFPanel groups;
    private NatGLayer layer;
    private List<Key> keys=List.of();
    private Stamp context;
    private Runnable invalidate=()->{};
    private SmoothSettings current;

    void bind(NatDPanel d,NatGLayer g,Runnable invalidate) {
        area=Objects.requireNonNull(d);
        layer=Objects.requireNonNull(g);
        this.invalidate=Objects.requireNonNull(invalidate);
        if(current!=null)syncHost(current.options);
    }
    private void syncHost(Options o) {
        if(area!=null)area.load(o.get(Slot.D));
        if(layer!=null){
            layer.reset();
            layer.choices(keys);
            layer.load(o.get(Slot.G));
        }
    }
    void context(Stamp stable){
        if(!Objects.equals(stable,context)){
            if(context!=null)reset();
            context=Objects.requireNonNull(stable);

        }
    }
    boolean enabled(SmoothSettings s){
        return s.options.fragments().values().stream().anyMatch(f->!f.fields().isEmpty());
    }
    boolean selection(){return area!=null&&area.selectionMode();}
    boolean busy(){return area!=null&&area.busy();}
    boolean bound(String ref){return bindings!=null&&bindings.bound(ref);}
    boolean editing(){return exclusive()||pending();}
    boolean pending(){return neighborhood.editing()||rounds.editing();}
    boolean exclusive(){
        return groups!=null&&groups.editing();
    }
    void reset(){
        context=null;
        if(area!=null)area.reset();
        if(layer!=null)layer.reset();
        dismiss();
    }
    void dismiss(){
        neighborhood.reset();rounds.reset();
        if(groups!=null)groups.reset();
    }

    void install(SmoothSettings s,boolean fresh){install(s,s.options,fresh);}
    private void install(SmoothSettings s,Options o,boolean fresh){
        var valid=check(s,o);
        var nextBindings=new NatFSettings(valid.registry);
        nextBindings.load(o.get(Slot.F));
        var nextKeys=valid.rules.keys();
        if(current!=null||fresh)invalidate.run();
        s.options=o;
        current=s;
        bindings=nextBindings;
        groups=new NatFPanel(bindings);
        keys=nextKeys;
        neighborhood.load(o.get(Slot.A));
        rounds.load(o.get(Slot.C));
        syncHost(o);
    }
    void ensure(SmoothSettings s){if(current!=s)install(s,false);}
    void apply(SmoothSettings s,Fragment f){
        require(s==current,"设置已变化，请重新打开编辑器");
        require(f.slot()!=Slot.H,"渐变设置不能用于平滑");
        var fragments=new EnumMap<Slot,Fragment>(Slot.class);
        fragments.putAll(s.options.fragments());
        if(f.fields().isEmpty())fragments.remove(f.slot());
        else fragments.put(f.slot(),f);
        var next=new Options(fragments);
        if(f.slot()==Slot.G){
            // G never invalidates a computation, changes a stamp or re-samples.
            layer.validateFor(f,keys);
            layer.load(f);
            s.options=next;
        }else{
            require(!busy()||f.slot()==Slot.D,"请先取消选区预览");
            install(s,next,false);
        }
    }
    void diagnostics(SmoothSettings s,Consumer<String> warn){
        if(layer==null)return;
        layer.choices(keys);
        layer.render(s.options.get(Slot.G),f->apply(s,f),warn);
    }
    void range(SmoothSettings s,Consumer<String> warn){
        if(area!=null)area.render(s.options.get(Slot.D),f->apply(s,f),warn);
    }
    void surface(SmoothSettings s){
        var area=s.options.get(Slot.A);
        boolean surface=NatASettings.parse(area,s.radius).surface();
        if(NatOptionsUi.option("表面",surface)){
            var values=new TreeMap<>(area.fields());
            if(surface)values.remove("surface");else values.put("surface","true");
            apply(s,new Fragment(Slot.A,1,values));
        }
        NatOptionsUi.help("只修改和采样正上方一格为空气的方块。按绘制前的状态判断，增减方块仍可处理相邻层。");
    }
    void modifiers(SmoothSettings s){NatBPanel.render(this,s);}
    void controls(SmoothSettings s,Consumer<String> warn){
        Consumer<Fragment> propose=f->apply(s,f);
        if(exclusive()){
            groups.render(s.options.get(Slot.F),propose,warn);
            return;
        }
        beginDisabled(rounds.editing());
        try{neighborhood.render(s.options.get(Slot.A),propose,warn);}
        finally{endDisabled();}
        beginDisabled(pending());
        try{
            if(NatOptionsUi.header("多属性绑定与形态序列","绑定"))groups.render(s.options.get(Slot.F),propose,warn);
        }finally{endDisabled();}
        beginDisabled(neighborhood.editing());
        try{
            if(NatOptionsUi.header("多轮迭代","迭代"))rounds.render(s.options.get(Slot.C),propose,warn);
        }finally{endDisabled();}
        if(pending()){
            textWrapped("请在"+(rounds.editing()?"多轮迭代":"邻域")+"中应用草稿，或取消本次修改。");
            if(NatOptionsUi.action("放弃草稿"))dismiss();
        }
    }
}
