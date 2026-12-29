package niuma.axiom;

import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.function.*;
import static niuma.axiom.ParallelApi.*;
import static niuma.axiom.SmoothStroke.P;
import static niuma.axiom.SmoothSettings.require;
import static niuma.axiom.NatHSettings.*;
import static niuma.axiom.NatHGradient.NatHGeometry;

/** One client-thread session. The region is staged fully before a display can arm confirmation. */
final class NatHSession implements SettingsPart {
    enum Target { START, END, NODE, LOW, HIGH, NONE }
    interface View {
        void stage(P p,State state,SmoothSettings frozen);
        void clear();
    }
    private final GradientHost host;
    private final View view;
    private final Thread owner=Thread.currentThread();
    private final NatHSettings options=new NatHSettings();
    private final ArrayList<P> middle=new ArrayList<>();
    private P a,b,corner1,corner2;
    private Stamp context;
    private Target picking=Target.START;
    private NatHRun active;
    private boolean confirming;
    static SmoothSettings defaultsForBrush(){
        var settings=new SmoothSettings();
        settings.edge=false;settings.radius=1;
        settings.selectOffset(SmoothSettings.Offset.OFF);
        return settings;
    }
    SmoothSettings base=defaultsForBrush();
    String message="";
    Progress progress;
    Map<String,Long> lastCounts=Map.of();
    NatHSession(GradientHost host,View view){
        this.host=Objects.requireNonNull(host);this.view=Objects.requireNonNull(view);
    }
    private void client(){require(Thread.currentThread()==owner,"渐变只允许在客户端主线程运行");}
    Config config(){return options.config();}
    public Fragment save(){return options.save();}
    public void validate(Fragment fragment){options.validate(fragment);}
    public void load(Fragment next){
        client();
        Config c=parse(next);
        if (c.mode()!=config().mode()) reset();
        else discard();
        options.load(next);
        lastCounts=Map.of();message="";
    }
    void replace(SmoothSettings settings,Fragment fragment){
        client();validate(fragment);settings.validate();
        reset();base=settings;base.freeze=true;options.load(fragment);
    }
    boolean busy(){return active!=null || confirming;}
    boolean ready(){return active!=null && active.displayed && !confirming;}
    Changes preview(){return active==null?null:active.result;}
    Target picking(){return picking;}
    List<P> nodes(){return List.copyOf(middle);}
    P position(Target pick){
        return switch (pick) {case START->a;case END->b;case LOW->corner1;case HIGH->corner2;default->null;};
    }
    boolean hasDraft(){return busy() || context!=null || picking!=Target.START;}
    void arm(Target target){
        client();
        require(!busy() && config().mode()!=Mode.OFF,"请先取消预览或选择渐变方式");
        require(target!=Target.NODE || config().mode()==Mode.PATH,"只有路径模式接受控制点");
        picking=target;message="";
    }
    void undoNode(){client();if (!busy() && !middle.isEmpty()) middle.removeLast();}
    void autoBounds(){client();if (!busy()){corner1=corner2=null;picking=next();}}
    private Target next(){return a==null?Target.START:b==null?Target.END:Target.NONE;}
    private void pick(P p,Stamp stamp){
        switch (picking) {
            case START -> a=p;
            case END -> b=p;
            case NODE -> {
                require(middle.size()<LIMIT-1,"路径最多 31 个内部控制点");
                require(!p.equals(middle.isEmpty()?a:middle.getLast()) && !p.equals(b),"相邻控制点重合");
                middle.add(p);
            }
            case LOW -> corner1=p;
            case HIGH -> corner2=p;
            case NONE -> {return;}
        }
        context=stamp;
        lastCounts=Map.of();
        picking=picking==Target.LOW && corner2==null?Target.HIGH:next();
        message="";
    }
    private boolean moved(Stamp now){
        return context!=null && (now==null || context.world()!=now.world() || context.tool()!=now.tool()
            || !context.dimension().equals(now.dimension()));
    }
    void watch(){
        client();
        if (!hasDraft()) return;
        try {
            if (moved(host.current())) {reset();message="工具或世界已切换，请重新取点";}
            else if (active!=null) active.stop.check();
        } catch (RuntimeException e) {fail(e);}
    }
    boolean input(Input input){
        client();
        if (input==null || input.event()==null) return false;
        switch(input.event()) {
            case CLEAR,DESELECT,WORLD_CHANGE,CANCEL -> {
                boolean handled=hasDraft();
                reset();if (handled) message="已取消，未提交";
                return handled;
            }
            case PRESS,CONFIRM -> {
                if (input.editing() || !input.overWorld()) return false;
                watch();
                if (input.stamp()==null || !input.stamp().equals(host.current())) return false;
                if (input.event()==Event.CONFIRM) {
                    if (!ready()) return false;
                    confirm();return true;
                }
                if (input.hit()==null || busy() || config().mode()==Mode.OFF || picking==Target.NONE) return false;
                try {pick(input.hit(),input.stamp());}
                catch (IllegalArgumentException e) {message=e.getMessage();}
                return true;
            }
            default -> {return false;}
        }
    }
    GradientPath path(){
        require(a!=null && b!=null,"请先在世界中设置起点和终点");
        var points=new ArrayList<P>();
        points.add(a);points.addAll(middle);points.add(b);
        return new GradientPath(points,save());
    }

    // Absolute integer coordinates. Do not infer membership from a bounding box.
    private record Box(int x,int y,int z,int dx,int dy,int dz) {
        static Box of(List<P> points) {
            int x=Integer.MAX_VALUE,y=x,z=x,X=Integer.MIN_VALUE,Y=X,Z=X;
            for (P p:points) {
                x=Math.min(x,p.x());X=Math.max(X,p.x());
                y=Math.min(y,p.y());Y=Math.max(Y,p.y());
                z=Math.min(z,p.z());Z=Math.max(Z,p.z());
            }
            long w=1L+X-x,h=1L+Y-y,d=1L+Z-z;
            require(w<=500000 && h<=500000 && d<=500000 && w*h*d<=500000,
                    "范围包围盒超过 50 万格，请缩小范围");
            return new Box(x,y,z,(int)w,(int)h,(int)d);
        }
        int size(){return dx*dy*dz;}
        P at(int i){return new P(x+i/dz/dy,y+(i/dz)%dy,z+i%dz);}
    }
    private Box bounds(NatHGeometry geometry){
        require((corner1==null)==(corner2==null),"请设置范围第二角或恢复自动范围");
        if (corner1!=null) return Box.of(List.of(corner1,corner2));
        boolean sphere=config().mode()==Mode.SPHERE;
        if (!sphere && config().mode()!=Mode.RADIAL) return Box.of(geometry.pts);
        double r=sphere?geometry.arc[geometry.n]:Math.hypot((double)b.x()-a.x(),(double)b.z()-a.z());
        require(r<500000,"半径过大，请缩小范围");
        int d=(int)Math.floor(r);
        return Box.of(List.of(new P(Math.subtractExact(a.x(),d),sphere?Math.subtractExact(a.y(),d):Math.min(a.y(),b.y()),
                        Math.subtractExact(a.z(),d)),
                new P(Math.addExact(a.x(),d),sphere?Math.addExact(a.y(),d):Math.max(a.y(),b.y()),
                        Math.addExact(a.z(),d))));
    }
    void start(Predicate<P> selection){
        client();
        if (busy()) return;
        lastCounts=Map.of();
        try {
            Stamp now=Objects.requireNonNull(host.current());
            if (moved(now)) {reset();message="世界已切换，请重新取点";return;}
            var shape=new NatHGeometry(path());
            var box=bounds(shape);
            var frozen=base.snapshot();
            long slots=0;
            boolean enabled=false;
            for (var e:frozen.rules.entrySet()) if (e.getValue().enabled) {
                enabled|=e.getValue().total()>0;
                slots+=(long)e.getValue().items.size()*frozen.catalog.specs.get(e.getKey()).owners.size();
                require(slots<=2_000_000L,"属性映射超过两百万，请减少目标或状态数");
            }
            require(enabled && !frozen.targets.isEmpty(),"请添加目标，并勾选至少一个有正权重的属性");
            context=now;picking=Target.NONE;
            active=new NatHRun(now,shape,box,frozen,Objects.requireNonNull(selection));
            active.stop.check();
            message="";progress=new Progress(0,box.size(),"筛选范围");
        } catch (RuntimeException e) {fail(e);}
    }
    private final class NatHRun {
        final Stamp stamp;
        final NatHGeometry shape;
        final Box box;
        final SmoothSettings frozen;
        final Predicate<P> selection;
        final BitSet membership=new BitSet();
        final Stop stop;
        private final List<P> targets=new ArrayList<>();
        private final Set<P> accepted=new HashSet<>();
        private int cursor,staged;
        private Step<Changes> step;
        private Changes result;
        private Iterator<Map.Entry<P,State>> models;
        private boolean displayed,spent;
        private long work,estimate;
        private final long interiorCost,endCost;
        NatHRun(Stamp stamp,NatHGeometry shape,Box box,SmoothSettings frozen,Predicate<P> selection){
            this.stamp=stamp;this.shape=shape;this.box=box;this.frozen=frozen;this.selection=selection;
            long keys=0,rows=0;
            for (var r:frozen.rules.values()) if (r.enabled) {keys++;rows+=r.items.size();}
            // Budget both scans, point merge and display. Endpoint search can visit every row.
            estimate=(long)box.size()*(shape.n+3);
            interiorCost=shape.n+10+keys*3;
            endCost=shape.n+10+keys+rows;
            Stop external=Objects.requireNonNull(host.stop(stamp));
            stop=()->active!=this || external.cancelled() || !stamp.equals(host.current());
        }
        void charge(long n){
            require(n>=0 && n<=SmoothStroke.MAX_WORK-work,"渐变工作超过两亿次，已取消");
            work+=n;
            if (work>SmoothStroke.WARNING) message="计算量较大，可按 Esc 取消";
        }
        boolean advance(Slice s){
            while (cursor<box.size() && s.more()) {
                s.meter().charge(shape.n+1);
                P p=box.at(cursor++);
                if (!selection.test(p)) continue;
                membership.set(cursor-1);
                var u=shape.map(p);
                if (u.isEmpty()) continue;
                estimate+=(u.getAsDouble()==0 || u.getAsDouble()==1)?endCost:interiorCost;
                require(estimate<=SmoothStroke.MAX_WORK,"预计工作超过两亿次，请缩小范围或状态列表");
                if (estimate>SmoothStroke.WARNING) message="预计工作超过两千万次，可按 Esc 取消";
                require(targets.size()<SmoothStroke.MAX_POINTS,"选中超过 25 万个位置，请缩小范围");
                targets.add(p);accepted.add(p);
            }
            if (cursor<box.size()) {progress=new Progress(cursor,box.size(),"筛选范围");return false;}
            require(!targets.isEmpty(),"范围和选区内没有可用位置");
            if (result==null) {
                if (!s.more()) return false;
                if (step==null) step=Objects.requireNonNull(host.preview(stamp,List.copyOf(targets),shape.path,
                        frozen,new NatHGradient(shape),p->{if (active==this) progress=p;}));
                if (!step.advance(s)) return false;
                result=Objects.requireNonNull(step.result());
                require(stamp.equals(result.stamp()),"预览代次已变，请重新预览");
                if (result.changed().isEmpty()) lastCounts=result.counts();
                require(!result.changed().isEmpty(),"没有净变化，未提交。请检查类型、属性、蒙版或保护条件");
                models=result.changed().entrySet().iterator();
            }
            while (models.hasNext() && s.more()) {
                s.meter().charge(1);
                var e=models.next();
                boolean exterior=frozen.edge && step instanceof NatSession nativeStep &&
                    nativeStep.job().original().at(e.getKey()).writable();
                boolean vertical=step instanceof NatSession session&&session.authorized(e.getKey(),e.getValue());
                require((accepted.contains(e.getKey())||exterior||vertical) && selection.test(e.getKey())
                    && (vertical || frozen.catalog.blocks.containsKey(e.getValue().block()) ||
                        frozen.cross && step instanceof NatSession run &&
                        run.reads.registry.block(e.getValue().block())!=null),"预览越界或目标类型不符");
                view.stage(e.getKey(),e.getValue(),frozen);
                staged++;
            }
            progress=new Progress(staged,result.changed().size(),"准备模型");
            return !models.hasNext();
        }
        int checked;
        boolean review(Slice slice) {
            while (checked<box.size()) {
                if (!slice.more()) {
                    progress=new Progress(checked,box.size(),"复核选区");
                    return false;
                }
                slice.meter().charge(1);
                checkMember(checked++);
            }
            if (step instanceof NatSession nativeStep && !nativeStep.review(slice)) {
                progress=new Progress(0,targets.size(),"复核快照与蒙版");
                return false;
            }
            return true;
        }
        void checkMember(int i) {
            if (membership.get(i)!=selection.test(box.at(i)))
                throw new CancellationException("范围内的选区成员已改变");
        }
        void checkRange() {
            // Even an original hole becoming selected invalidates this preview.
            charge(box.size());
            for (int i=0;i<box.size();i++) {
                if ((i&31)==0) stop.check();
                checkMember(i);
            }
        }
    }
    /** A failed/partial render can never unlock confirm. The callback must actually draw this object. */
    void frame(long deadline,Consumer<Changes> display){
        frameWhen(deadline,c->{display.accept(c);return true;});
    }
    void redraw(){client();if(active!=null)active.displayed=false;}
    Slice displaySlice(long deadline) {
        client();
        var run=Objects.requireNonNull(active);
        return new Slice(deadline,run.stop,run::charge);
    }
    void frameWhen(long deadline,Predicate<Changes> display){
        client();watch();
        var run=active;
        if (run==null || confirming) return;
        try {
            if (!run.displayed && !run.advance(new Slice(deadline,run.stop,run::charge))) return;
            run.stop.check();
            boolean visible=display.test(run.result);
            run.stop.check();
            if (!visible) {run.displayed=false;progress=new Progress(0,1,"准备预览");return;}
            if (!run.displayed && !run.review(new Slice(deadline==Long.MAX_VALUE?deadline:
                    System.nanoTime()+3_000_000L,run.stop,run::charge))) return;
            run.displayed=true;
            progress=null;
        } catch (RuntimeException e) {fail(e);}
    }
    Result confirm(){
        client();
        if (!ready() || active.spent) return Result.CANCELLED;
        var run=active;
        run.spent=true;confirming=true;
        Result result=Result.INVALID;
        try {
            run.stop.check();
            var gate=Objects.requireNonNull(host.gate());
            run.checkRange();
            run.stop.check();
            result=Objects.requireNonNull(gate.confirm(run.result,run.stop));
            message=switch(result) {
                case SENT -> "已将 "+run.result.changed().size()+" 处修改交给宿主";
                case EMPTY -> "无修改，未提交";
                case STALE -> "预览已过期，请重新预览";
                case DENIED -> "权限不足，未提交";
                case CANCELLED -> "已取消，未提交";
                case INVALID -> "最终保护检查未通过";
                case ALREADY_SENT -> "本次预览已处理";
            };
        } catch (CancellationException e) {result=Result.CANCELLED;message="预览已失效，请重试";}
        catch (RuntimeException e) {message="确认异常，请核对历史记录。不会自动重发";}
        finally {discard();confirming=false;}
        return result;
    }
    void fail(RuntimeException e){
        client();
        discard();
        message=e instanceof IllegalArgumentException || e instanceof CancellationException
            ?Objects.toString(e.getMessage(),"渐变失效，请重试"):"渐变操作异常，已停止。请检查选区、权限和设置";
    }
    private void discard(){
        var old=active;active=null;progress=null;
        if (old==null) return;
        // Detach before any external callbacks. A stale stop token stays cancelled forever.
        try {if (old.step!=null) old.step.close();} catch (RuntimeException e) {message="计算资源释放异常";}
        try {view.clear();} catch (RuntimeException e) {message="模型释放异常";}
        try {host.overlay().clear();} catch (RuntimeException e) {message="图层释放异常";}
        try {host.clear();} catch (RuntimeException e) {message="宿主清理异常";}
    }
    int lock;
    void finishPaint(String status){
        if(lock==0)reset();
        else if(lock==1){b=null;middle.clear();picking=Target.END;}
        message=status;
    }
    void reset(){
        client();discard();context=null;middle.clear();
        a=b=corner1=corner2=null;picking=Target.START;message="";lastCounts=Map.of();
    }
}
