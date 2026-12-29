package niuma.axiom;

import com.moulberry.axiom.Axiom;
import com.moulberry.axiom.custom_blocks.CustomBlockState;
import com.moulberry.axiom.editor.*;
import com.moulberry.axiom.editor.widgets.SelectBlockWidget;
import com.moulberry.axiom.tools.Tool;
import imgui.moulberry92.type.ImString;
import java.io.IOException;
import java.util.*;
import java.util.function.Consumer;
import net.minecraft.*;
import static imgui.moulberry92.ImGui.*;
import static niuma.axiom.ParallelApi.*;
import static niuma.axiom.SmoothSettings.require;
import static niuma.axiom.NatHSettings.*;
import static niuma.axiom.NatHSession.Target;

/** Local ImGui callback. Shared block picker, source icons, rule editor and strict preset schema. */
final class NatHPanel {
    private final NatHSession s;
    private final com.moulberry.axiom.editor.widgets.BrushWidget brush;
    private NatHPresets presets;
    private String selected="默认";
    private SelectBlockWidget picker;
    private SmoothEditor editor;
    private ArrayList<Knot> draft;
    private ImString title,seed;
    private boolean managing;
    NatHPanel(NatHSession session,com.moulberry.axiom.editor.widgets.BrushWidget brush){this.s=session;this.brush=brush;}
    boolean editing(){return picker!=null || editor!=null || draft!=null;}
    boolean cancelEditor(){
        if (!editing()) return false;
        picker=null;editor=null;draft=null;s.message="已放弃编辑";
        return true;
    }
    void dismiss(){picker=null;editor=null;draft=null;seed=null;title=null;managing=false;}
    void warn(RuntimeException e){
        s.message=e instanceof IllegalArgumentException?Objects.toString(e.getMessage(),"请检查输入"):"渐变操作未完成，请核对设置";
    }
    void install(NatHPresets.Loaded loaded){
        s.replace(loaded.settings(),loaded.h());s.lock=0;dismiss();selected="已载入";
        s.message=s.base.edge?"已载入，请重新取点。平滑边缘会修改渐变主体外 "+s.base.radius+" 格内的兼容方块。":"已载入渐变设置，请重新取点";
        if(NatModifiers.of(s.base.options.get(Slot.B)).vertical())s.message+=" 已启用方块增减，请核对预览。";
    }
    void validateSeed(){
        if (seed==null) return;
        try {s.base.seed=Long.parseLong(seed.get().strip());}
        catch (NumberFormatException e) {throw new IllegalArgumentException("随机种子须为 64 位有符号整数");}
    }
    // Use the available column and font scale. Preserve the ImGui ID across line breaks.
    private static boolean wide(String label){
        int columns=Math.max(2,(int)(getContentRegionAvailX()/Math.max(1,getFontSize()))-1);
        var lines=new StringJoiner("\n");
        for (int i=0;i<label.length();i+=columns)
            lines.add(label.substring(i,Math.min(label.length(),i+columns)));
        return button(lines+"###"+label,-1,0);
    }
    private static boolean option(String label,boolean value){
        if (getContentRegionAvailX()>=getFrameHeight()+(label.length()+1)*getFontSize())
            return checkbox(label,value);
        boolean changed=checkbox("##"+label,value);
        sameLine();textWrapped(label);
        return changed;
    }
    private void presets() throws IOException {
        if (presets==null) {
            presets=new NatHPresets(Axiom.getInstance().getConfigDirectory().resolve("tool_presets").resolve(NatHTool.ID));
            presets.refresh();
        }
        setNextItemWidth(-getFrameHeight()-getStyle().getItemSpacingX());
        if (beginCombo("##渐变预设",selected)) {
            try {
                if (selectable("新建默认")) {
                    install(new NatHPresets.Loaded(NatHSession.defaultsForBrush(),defaults(Mode.LINE).fragment()));selected="默认";
                }
                for (var file:presets.files()) {
                    var label=SmoothPresets.label(file);
                    if (selectable(label+"##"+file.getFileName())) {
                        install(presets.open(file));selected=label;
                    }
                    SmoothPanel.hint(file.getFileName().toString());
                }
            } finally {endCombo();}
        }
        sameLine();
        if (button("+##gradient_save",getFrameHeight(),getFrameHeight())) managing=!managing;
        SmoothPanel.hint("另存预设");
        if (managing) {
                if (title==null) title=new ImString("渐变",180);
                textWrapped("仅保存渐变和属性设置，不保存坐标与蒙版。");
                setNextItemWidth(-getFontSize()*4);inputText("##预设名称",title);
                sameLine();
                if (button("保存")) {
                    validateSeed();presets.save(title.get(),s.base,s.save());
                    selected=title.get().strip();s.message="已另存，保留先前版本";managing=false;
                }
                int command=NatOptionsUi.actions("刷新","复制预设","粘贴预设");
                if(command==0)presets.refresh();
                if(command==1){validateSeed();setClipboardText(NatHPresets.encode(s.base,s.save()));s.message="已复制渐变预设";}
                if(command==2)install(NatHPresets.decode(getClipboardText()));
        }
    }
    private void curve(Config c,Consumer<Fragment> propose){
        if (draft==null) {
            textWrapped("分段直线插值，共 "+c.curve().size()+" 个节点。");
            if (wide("编辑曲线")) draft=new ArrayList<>(c.curve());
            return;
        }
        textWrapped("横轴为沿线位置，纵轴为列表比例。横轴递增，两轴均为 0 到 1。");
        int remove=-1,insert=-1;
        for (int i=0;i<draft.size();i++) {
            var knot=draft.get(i);
            pushID(i);
            try {
                textUnformatted("节点 "+(i+1));
                boolean inside=i>0 && i<draft.size()-1;
                double x=knot.x();
                if (inside) x=SmoothPanel.numeric("位置",x,0,1);
                else textUnformatted("位置 "+x);
                double y=SmoothPanel.numeric("输出",knot.y(),0,1);
                draft.set(i,new Knot(x,y));
                boolean more=i+1<draft.size()&&draft.size()<LIMIT;
                if(inside&&more){
                    int action=NatOptionsUi.actions("移除此点","在后面插点");
                    if(action==0)remove=i;else if(action==1)insert=i;
                }else if(inside&&wide("移除此点"))remove=i;
                else if(more&&wide("在后面插点"))insert=i;
            } finally {popID();}
        }
        if (remove>=0) draft.remove(remove);
        else if (insert>=0) {
            var a=draft.get(insert);var b=draft.get(insert+1);
            draft.add(insert+1,new Knot((a.x()+b.x())/2,(a.y()+b.y())/2));
        }
        int action=NatOptionsUi.actions("恢复直线","应用","取消修改");
        if(action==0)draft=new ArrayList<>(LINEAR);
        if(action==1){
            var next=new Config(Mode.CURVE,c.clamp(),c.reverse(),.5,draft);
            propose.accept(next.fragment());draft=null;
        }
        if(action==2)draft=null;
    }
    private boolean modes(Config c,Consumer<Fragment> propose){
        if (draft!=null) {curve(c,propose);return true;}
        Mode[] shapes={Mode.LINE,Mode.RADIAL,Mode.SPHERE,Mode.HEIGHT};
        String[] labels={"直线","径向 XZ","球形","高度"};
        for(int i=0;i<shapes.length;i++){
            if(i>0)NatOptionsUi.next(18);
            if(radioButton(labels[i],c.mode()==shapes[i])&&c.mode()!=shapes[i]){
                propose.accept(switchMode(c,shapes[i]).fragment());return true;
            }
        }
        NatOptionsUi.help("直线取投影，径向只看 XZ，球形计算三维距离，高度按 Y 变化。切换方式会清空取点。");
        boolean basic=Arrays.asList(shapes).contains(c.mode());
        setNextItemWidth(-getFontSize()*5);
        if(beginCombo("渐变方式",basic?"按上方形状":c.mode().label)){
            try{
                if(selectable("按上方形状")&&!basic){propose.accept(switchMode(c,Mode.LINE).fragment());return true;}
                for(Mode m:List.of(Mode.BOTH,Mode.PATH,Mode.CURVE,Mode.OFF))
                    if(selectable(m.label)&&m!=c.mode()){propose.accept(switchMode(c,m).fragment());return true;}
            }finally{endCombo();}
        }
        if(c.mode()==Mode.OFF)return false;
        boolean clamp=c.clamp(),reverse=c.reverse();
        double peak=c.peak();
        if (c.mode()==Mode.BOTH) peak=SmoothPanel.numeric("峰值位置",peak,.00001,.99999);
        if (option("反向输出",reverse)) reverse=!reverse;
        NatOptionsUi.next(15);
        if (option("夹紧到边缘",clamp)) clamp=!clamp;
        NatOptionsUi.help("勾选后只在范围内绘制渐变主体，取消勾选则向外沿用端值。夹紧不限制外围过渡。");
        var flags=NatModifiers.of(s.base.options.get(Slot.B));
        boolean add=flags.add(),remove=flags.remove();
        if(option("增加方块",add))add=!add;
        NatOptionsUi.next(15);
        if(option("减少方块",remove))remove=!remove;
        NatOptionsUi.help("坐标偏移使索引超出列表时，在上方空气中增加一格，或移除本格并将余量写入兼容下层。主体和外围均按过渡后数值判断，每列至多一次。抖动不触发增减。");
        if(add!=flags.add()||remove!=flags.remove())NatHPresets.modifiers(s.base,add,remove);
        if((add||remove)&&s.base.offset==SmoothSettings.Offset.OFF)
            textWrapped("启用坐标偏移后，渐变才可能超出属性列表。");
        if (option("平滑边缘",s.base.edge)) s.base.edge=!s.base.edge;
        NatOptionsUi.help("保留笔刷内部的完整渐变，向外过渡到原状态。拖动时动态预览，松开时按最终路径一起提交。");
        if(s.base.edge){
            int[] radius={s.base.radius};setNextItemWidth(-getFontSize()*7);
            if(sliderInt("外部过渡半径##edge",radius,1,8))s.base.radius=Math.clamp(radius[0],1,8);
            if(radioButton("XYZ 三维",!s.base.edgeXZ))s.base.edgeXZ=false;
            NatOptionsUi.next(18);
            if(radioButton("XZ 水平",s.base.edgeXZ))s.base.edgeXZ=true;
            NatOptionsUi.help("XYZ 向球形范围扩展。XZ 在每个笔刷格所在的高度水平扩展。增减方块也受选区和蒙版限制。");
        }
        if (clamp!=c.clamp() || reverse!=c.reverse() || peak!=c.peak()) {
            propose.accept(new Config(c.mode(),clamp,reverse,peak,c.curve()).fragment());return true;
        }
        if (c.mode()==Mode.CURVE) curve(c,propose);
        return draft!=null;
    }
    private void locking(Mode mode){
        String[] locks={"不固定","固定起点","固定两点"};
        for(int i=0;i<3;i++){
            if(i>0)NatOptionsUi.next(18);
            if(radioButton(locks[i],s.lock==i)&&s.lock!=i){
                s.lock=i;
                if(s.position(Target.END)!=null)s.finishPaint("");
            }
        }
        NatOptionsUi.help("第一次右键确定起点，第二次按住右键拖绘，松开提交。按固定方式保留坐标，Esc 清空。");
        if(mode==Mode.PATH&&s.position(Target.START)!=null){
            int action=NatOptionsUi.actions(s.picking()==Target.NODE?"等待取点":"添加控制点","撤回末点");
            if(action==0)s.arm(Target.NODE);
            if(action==1)s.undoNode();
        }
    }
    private void strip(Config c){
        if(c.mode()==Mode.OFF)return;
        for(var spec:s.base.catalog.specs.values()){
            var r=s.base.rules.get(spec.key);
            if(!r.enabled||r.items.isEmpty()||r.total()==0)continue;

            float side=getFrameHeight(),gap=getStyle().getItemSpacingX();
            int n=Math.min(8,(int)((getContentRegionAvailX()+gap)/(side+gap)));
            if(n<2)return;
            for(int j=0;j<n;j++){
                if(j>0)sameLine();
                double u=(double)j/(n-1);
                if(c.mode()==Mode.BOTH)u=u<=c.peak()?u/c.peak():(1-u)/(1-c.peak());
                if(c.mode()==Mode.CURVE)for(int i=1;i<c.curve().size();i++){
                    var a=c.curve().get(i-1);var b=c.curve().get(i);
                    if(u<=b.x()){u=a.y()+(u-a.x())*(b.y()-a.y())/(b.x()-a.x());break;}
                }
                int index=(int)Math.round((c.reverse()?1-u:u)*(r.items.size()-1));
                var row=r.items.get(index);
                var source=spec.sources.stream().filter(b->spec.properties.get(b).method_11900(row.value()).isPresent()).findFirst().orElseThrow();
                var prop=spec.properties.get(source);
                var v=prop.method_11900(row.value());
                if(v.isPresent()&&row.w()>0){
                    var state=(CustomBlockState)(Object)source.method_9564().method_11657(prop,v.get());
                    ImGuiHelper.drawBlockState(getWindowDrawList(),state,getCursorScreenPosX(),getCursorScreenPosY(),side);
                }
                dummy(side,side);SmoothPanel.hint(spec.name+" · "+row.value()+" · 列表顺序示意，不含随机取样");
            }
            return;
        }
    }
    private static boolean valid(CustomBlockState v){return (Object)v instanceof class_2680 b && !b.method_26215();}
    private void add(class_2680 block){
        require(block!=null && !block.method_26215(),"请选择实际注册的非空气方块");
        String id=Presets.key(block.method_26204());
        require(Presets.block(id)==block.method_26204(),"方块注册不匹配");
        var next=new ArrayList<>(s.base.targets);next.add(id);s.base.indexed(next,s.base.cross);
    }
    private void blocks(){
        String remove=null;
        for (String id:s.base.targets) {
            pushID(id);
            try {
                var b=s.base.catalog.blocks.get(id);
                float side=getFrameHeight();
                ImGuiHelper.drawBlockState(getWindowDrawList(),(CustomBlockState)(Object)b.method_9564(),
                        getCursorScreenPosX(),getCursorScreenPosY(),side);
                dummy(side,side);sameLine();
                if (smallButton("移除")) remove=id; sameLine();
                textWrapped(class_1074.method_4662(b.method_9539()));SmoothPanel.hint(id);
            } finally {popID();}
        }
        if (remove!=null) {
            var ids=new ArrayList<>(s.base.targets);ids.remove(remove);s.base.indexed(ids,s.base.cross);
        }
        boolean search=button("+ 添加方块"),middle=isItemClicked(2);
        SmoothPanel.hint("点击搜索，中键读取当前方块，也可从调色板拖入");
        var drop=ImGuiHelper.blockStateDragDropTarget();
        if (drop!=null) {
            require(valid(drop),"仅支持注册的非空气方块");add((class_2680)(Object)drop);
        } else if (middle) add(Tool.getActiveBlock());
        else if (search) {picker=new SelectBlockWidget(false);picker.setFilter(NatHPanel::valid);picker.open();}
        NatOptionsUi.next(15);
        if (option("跨方块类型",s.base.cross)) s.base.indexed(s.base.targets,!s.base.cross);
        NatOptionsUi.help("开启后也处理未添加但带有兼容同名属性的方块。保留各自材质和未选属性。");
        if(s.base.cross){
            if(option("按比例匹配",s.base.proportional))s.base.proportional=!s.base.proportional;
            NatOptionsUi.help("默认按原值匹配。开启后整数按合法值顺序换算，例如 8 层中的 4 对应 16 层中的 8。");
        }
        if (picker!=null) {
            var vp=getMainViewport();setNextWindowPos(vp.getCenterX(),vp.getCenterY(),8,.5f,.5f);
            picker.render("渐变目标",EditorUI.getBlockList());
            var block=picker.getResultState();
            if (block!=null) {picker=null;add((class_2680)(Object)block);}
            else if (!isPopupOpen("",imgui.moulberry92.flag.ImGuiPopupFlags.AnyPopupId)) picker=null;
        }
    }
    private void properties(){
        if (s.base.catalog.specs.isEmpty()) textWrapped("添加带属性的方块，再勾选要调整的属性。");
        for (var spec:s.base.catalog.specs.values()) {
            pushID(spec.key);
            try {
                var rule=s.base.rules.get(spec.key);
                if (checkbox("##启用",rule.enabled)) rule.enabled=!rule.enabled;
                sameLine();SmoothPanel.sourceIcons(spec);
                if (SmoothPanel.propertyEditor(spec,spec.type()+" · "+rule.items.size()+" 项\n"+
                        String.join("\n",spec.owners.keySet()))) editor=new SmoothEditor(spec,rule);
                if (rule.total()==0) textWrapped("权重全零，此键暂停");
            } finally {popID();}
        }
        if (editor!=null) {
            if (!isPopupOpen(SmoothEditor.POPUP)) openPopup(SmoothEditor.POPUP);
            if (!editor.render(s.base)) editor=null;
        }

    }
    private void offset(){
        var base=s.base;
        var choices=SmoothSettings.Offset.values();
        for(var choice:choices){
            if(choice!=SmoothSettings.Offset.OFF)NatOptionsUi.next(17);
            String label=switch(choice){case OFF->"关闭";case Y->"Y 高度差";case XYZ->"XYZ 距离";};
            if(radioButton(label,base.offset==choice))base.selectOffset(choice);
        }
        NatOptionsUi.help("按渐变参考高度与方块的 Y 差换算列表索引。XYZ 还会按离渐变轴的距离减弱效果。");
        if(base.offset==SmoothSettings.Offset.XYZ)
            base.k=SmoothPanel.numeric("距离衰减系数 k",base.k,0,1e6);
        if(base.offset==SmoothSettings.Offset.Y && base.edge&&!base.edgeXZ){
            base.k=SmoothPanel.numeric("高处额外权重 k",base.k,0,1e6);
            SmoothPanel.hint("仅在平滑边缘时增加上方邻格的权重。");
        }
        if(!base.rules.isEmpty()&&button("套用列表长度"))
            base.catalog.specs.forEach((id,spec)->{
                var rule=base.rules.get(id);rule.height=spec.bool()?0:rule.items.size();
            });
        if(base.hasLayerScale()&&button("套用标准层高"))base.useLayerScale();
    }
    private void safety(){
        if (seed==null) seed=new ImString(Long.toString(s.base.seed),40);
        setNextItemWidth(-getFontSize()*10);
        if (inputText("随机种子##种子",seed)) validateSeed();
        sameLine();
        if (button("随机")) {s.base.seed=java.util.concurrent.ThreadLocalRandom.current().nextLong();seed=null;}
        s.base.jitter=SmoothPanel.slider("中间点抖动",s.base.jitter,0,Math.max(2,(float)s.base.jitter));
        NatOptionsUi.help("仅扰动中间点。0 关闭，首尾保持有效端值。");
    }
    private static String reason(String code){
        if (code.startsWith("H_KEY_")) return "属性 · "+reason(code.substring(6));
        for (var r:SmoothStroke.Reason.values()) if (r.name().equals(code)) return r.label;
        return switch(code) {
            case "H_NO_ENDPOINT" -> "没有有效端值";
            case "H_NO_KEY" -> "无可用属性";
            case "H_READ_ONLY" -> "只读范围";
            case "H_CHANGED" -> "预计修改";
            case "H_EDGE_CHANGED" -> "外围修改";
            case "H_CORE_CHANGED" -> "主体修改";
            case "H_SCANNED" -> "扫描位置";
            case "ADDED" -> "增加方块";
            case "REMOVED" -> "减少方块";
            case "H_LOWER" -> "下层余量";
            case "VERTICAL_BLOCKED" -> "增减位置不可写";
            case "VERTICAL_CONFLICT" -> "增减冲突";
            case "H_OUTSIDE" -> "端点以外";
            case "H_DETAIL_LIMIT" -> "未展开的明细";
            default -> "其他保护条件";
        };
    }
    private void stats(Map<String,Long> counts){
        if(!counts.isEmpty()){
            long changed=counts.getOrDefault("H_CHANGED",0L);
            textWrapped("渐变统计 · 修改 "+changed+" 格");
            if(isItemHovered()){
                var detail=new StringJoiner(System.lineSeparator());
                new TreeMap<>(counts).forEach((k,v)->detail.add(reason(k)+" "+v));
                setTooltip(detail.toString());
            }
        }
    }
    void render(Fragment f,Consumer<Fragment> propose,Consumer<String> warn){
        pushID(NatHTool.ID);
        try {
            textUnformatted("状态渐变");
            if (s.busy()) {if(!s.message.isBlank())textWrapped(s.message);return;}
            var c=parse(f);
            if(draft==null){
                SmoothPanel.section("目标方块");NatOptionsUi.list(this::blocks);
                SmoothPanel.section("状态属性");NatOptionsUi.list(this::properties);
            }
            if (!s.message.isBlank()) textWrapped(s.message);
            if(draft!=null){curve(c,propose);return;}
            stats(s.lastCounts);
            SmoothPanel.section("笔刷");brush.displayImgui();
            SmoothPanel.section("渐变");
            if(modes(c,propose))return;
            strip(c);locking(c.mode());
            SmoothPanel.section("坐标偏移");offset();
            SmoothPanel.section("噪声");safety();
            SmoothPanel.section("预设");presets();
        } catch (IOException ex) {warn.accept("读写渐变预设失败，请检查目录和文件");}
        catch (RuntimeException ex) {warn(ex);warn.accept(s.message);}
        finally {popID();}
    }
}
