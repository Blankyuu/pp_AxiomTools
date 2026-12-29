package niuma.axiom;

import java.util.*;
import java.util.function.*;
import java.util.concurrent.CancellationException;
import net.minecraft.*;
import com.moulberry.axiom.render.regions.ChunkedBlockRegion;
import com.moulberry.axiom.utils.RegionHelper;
import static niuma.axiom.SmoothSettings.require;
import static niuma.axiom.SmoothStroke.P;
import static niuma.axiom.ParallelApi.*;

/** One displayed, immutable request. D, H and the extended brush all end here. */
final class NatSession implements Step<Changes>,Commit {
    final Stamp stamp;
    final NatReadSet reads;
    private final List<P> targets;
    private final NatDArea area;
    private final Set<P> anchors;
    private final long volume;
    private final GradientPath path;
    private final Gradient mapper;
    private final Consumer<Progress> progress;
    private final BooleanSupplier valid;
    private final Consumer<Map<P,class_2680>> submit;
    private final Map<P,Site> sites;
    private final int dx,dy,dz,span;
    private final List<P> gradientOffsets;
    private final NatHGradient.NatHGeometry clip;
    private final List<P> paint;
    private final boolean surface;
    private Iterator<Map.Entry<P,Site>> checkingSurface;
    private Map<P,Site> filtered;
    private int coreSize=-1;
    private int point,tap;
    private NatEngine engine;
    private Job job;
    private Changes answer;
    private boolean closed,consumed;
    private Iterator<Map.Entry<P,State>> outputs;
    private final Map<P,class_2680> nativeRows=new LinkedHashMap<>();
    private Iterator<Map.Entry<P,NatReadSet.Cell>> checking;
    private SmoothStroke.Access reviewView;
    private Meter outer;
    private NatVertical terrain;
    private Changes prepared;
    private Set<P> removed;
    void afterRemoval(Set<P> holes){removed=Set.copyOf(holes);}

    private static NatReadSet current(SmoothSettings frozen) {
        var level=Objects.requireNonNull(class_310.method_1551().field_1687,"未进入世界");
        return new NatReadSet(frozen,NatDSelection.current(),()->new SmoothWorld(level));
    }
    NatSession(Stamp stamp,List<P> targets,SmoothSettings frozen,GradientPath path,Gradient mapper,
               Consumer<Progress> progress,BooleanSupplier valid,Consumer<Map<P,class_2680>> submit) {
        this(stamp,targets,current(frozen),null,Set.of(),0,path,mapper,progress,valid,submit);
    }
    NatSession(Stamp stamp,List<P> targets,NatReadSet reads,NatDArea area,Set<P> anchors,long volume,
               GradientPath path,Gradient mapper,Consumer<Progress> progress,BooleanSupplier valid,
               Consumer<Map<P,class_2680>> submit) {
        reads.client();
        this.stamp=stamp;this.reads=reads;this.area=area;
        this.anchors=Set.copyOf(anchors);this.volume=volume;
        this.targets=List.copyOf(targets);
        this.path=path;this.mapper=mapper;this.progress=progress;this.valid=valid;this.submit=submit;
        require(!targets.isEmpty()&&targets.size()<=SmoothStroke.MAX_POINTS,"目标数量无效或超过 25 万格");
        var s=reads.s;
        sites=area==null?new LinkedHashMap<>():area.cells();
        var cfg=NatASettings.parse(s.options.get(Slot.A),s.radius);
        boolean edge=path==null&&s.edge;
        surface=path==null&&cfg.surface();
        dx=edge?cfg.x():0;dy=edge?cfg.y():0;dz=edge?cfg.z():0;
        gradientOffsets=path==null?List.of():NatHPlan.offsets(s);
        clip=gradientOffsets.isEmpty()?null:new NatHGradient.NatHGeometry(path);
        paint=clip==null?this.targets:new ArrayList<>();
        span=path!=null?gradientOffsets.size():edge?(2*dx+1)*(2*dy+1)*(2*dz+1):0;
        NatLimit.check((long)span*targets.size()<=SmoothStroke.MAX_WORK-reads.work,"采集量超限，请缩小范围");
    }
    Job job(){reads.client();return Objects.requireNonNull(job);}
    boolean authorized(P p,State state){return terrain!=null&&terrain.authorized(p,state);}
    Map<P,class_2680> rows(){result();return Collections.unmodifiableMap(nativeRows);}
    private void check() {
        reads.client();
        if(!valid.getAsBoolean()||!reads.sameSize())throw new CancellationException("操作或选区已失效");
    }
    private void charge(long cost) {
        reads.charge(cost);
        if(outer!=null)outer.charge(cost);
        if(!reads.warned&&reads.work>SmoothStroke.WARNING){
            reads.warned=true;
            progress.accept(new Progress(reads.work,SmoothStroke.MAX_WORK,"超过 2000 万次，可按 Esc 取消"));
        }
    }
    private boolean sample(Slice slice) {
        // Finish the entire clipped footprint before appending any exterior
        // candidates. Every new path revision reclassifies the frozen reads.
        while(point<targets.size()) {
            if(!slice.more())return false;
            charge(1);
            P p=targets.get(point++);
            if(area==null) {
                if(clip!=null){
                    charge(clip.n+1);
                    if(clip.config.clamp()&&clip.map(p).isEmpty())continue;
                    paint.add(p);
                }
                Site site=reads.site(p,true);
                if(path!=null&&volume==0&&!reads.cell(p).member())throw new CancellationException("渐变选区已变化");
                require(sites.putIfAbsent(p,site)==null,"目标位置重复");
            } else require(sites.get(p).writable(),"选区目标已失效");
        }
        if(coreSize<0)coreSize=paint.size();
        while(span>0&&point<targets.size()+coreSize) {
            if(!slice.more())return false;
            P p=paint.get(point-targets.size());
            if(!sites.get(p).writable()){point++;charge(1);continue;}
            while(tap<span){
                if((tap&15)==0&&!slice.more())return false;
                P q;
                if(path!=null)q=NatHPlan.neighbor(p,gradientOffsets.get(tap++));
                else{
                    int k=tap++,z=k%(2*dz+1)-dz;
                    k/=2*dz+1;
                    int y=k%(2*dy+1)-dy,x=k/(2*dy+1)-dx;
                    q=new P(Math.addExact(p.x(),x),Math.addExact(p.y(),y),Math.addExact(p.z(),z));
                }
                charge(1);
                if(sites.containsKey(q))continue;
                if(clip!=null){
                    var candidate=reads.site(q,true);
                    if(candidate.writable()){
                        NatLimit.check(paint.size()<SmoothStroke.MAX_POINTS,"渐变主体与外围合计超过 25 万格");
                        paint.add(q);
                    }else candidate=new Site(null,false,candidate.air(),candidate.reason());
                    sites.put(q,candidate);
                    continue;
                }
                if(removed!=null&&removed.contains(q)){sites.put(q,new Site(null,false,true,"TYPE"));continue;}
                if(area==null)sites.put(q,reads.site(q,false));else area.at(q);
            }
            tap=0;point++;
        }
        return true;
    }
    // Filter the frozen domain once, before the first iteration. Keep the
    // selection cache intact for its separate region and commit checks.
    private boolean surfaceReady(Slice slice){
        if(!surface)return true;
        if(checkingSurface==null){
            filtered=new LinkedHashMap<>();
            checkingSurface=sites.entrySet().iterator();
        }
        while(checkingSurface.hasNext()){
            if(!slice.more())return false;
            charge(1);
            var entry=checkingSurface.next();
            P p=entry.getKey();
            Site site=entry.getValue();
            if(site.valid()){
                P up=new P(p.x(),Math.addExact(p.y(),1),p.z());
                var above=reads.state(up);
                boolean lower=removed!=null&&removed.contains(up)&&site.target();
                if(!lower&&(above==null||!above.method_26215()))
                    site=new Site(null,site.target(),false,"SURFACE");
            }
            filtered.put(p,site);
        }
        return true;
    }
    public boolean advance(Slice slice) {
        check();slice.stop().check();
        require(!closed,"预览计算已关闭");
        if(answer!=null)return true;
        outer=slice.meter();
        if(engine==null){
            if(!sample(slice)){
                progress.accept(new Progress(point,targets.size()*(span>0?2L:1L),"采集快照"));
                return false;
            }
            if(!surfaceReady(slice))return false;
            Map<P,Site> domain=surface?filtered:sites;
            var original=new Snapshot(stamp,paint,domain);
            filtered=null;checkingSurface=null;
            if(area!=null)reads.charge(area.cells().size()-targets.size());
            var s=reads.s;
            engine=new NatEngine(reads.registry,s,original,s.options,anchors,reads.work,volume,
                 (p,v)->original.at(p).writable()?reads.reject(p,v):"MASK",path,mapper,progress,coreSize);
        }
        if(outputs==null) {
            if(!engine.advance(new Slice(slice.untilNanos(),slice.stop(),this::charge)))return false;
            job=engine.job();
            prepared=engine.result();
            if(removed==null&&(!engine.overflow.isEmpty()||engine.layerEdits())){
                if(terrain==null)terrain=new NatVertical(engine,reads,targets,volume,progress,valid);
                if(!terrain.advance(slice))return false;
                prepared=terrain.result();
            }
            outputs=prepared.changed().entrySet().iterator();
        }
        while(outputs.hasNext()){
            if(!slice.more())return false;
            charge(1);
            var e=outputs.next();
            var site=job.original().at(e.getKey());
            require((site.writable()&&!site.state().equals(e.getValue())||terrain!=null&&terrain.authorized(e.getKey(),e.getValue()))
                    &&reads.reject(e.getKey(),e.getValue()).isEmpty(),
                    "生成预览时方块已失效");
            nativeRows.put(e.getKey(),Objects.requireNonNull(reads.resolve(e.getKey(),e.getValue())));
        }
        check();
        if(terrain!=null&&!reads.s.freeze){
            for(var e:nativeRows.entrySet()){
                P p=e.getKey();
                require(reads.stable(p,e.getValue(),q->nativeRows.containsKey(q)?nativeRows.get(q):reads.state(q)),
                    "增减后的邻接状态不稳定，未提交");
            }
        }
        answer=prepared;
        require(stamp.equals(answer.stamp())&&nativeRows.size()==answer.changed().size(),"预览代次或数量不符");
        return true;
    }
    public Changes result(){reads.client();return Objects.requireNonNull(answer,"预览未完成");}
    public void close(){
        reads.client();
        if(closed)return;
        closed=true;
        if(terrain!=null)terrain.close();
        if(engine!=null){engine.close();engine=null;}
    }
    private boolean unchanged(Map.Entry<P,NatReadSet.Cell> e,SmoothStroke.Access live){
        return e.getValue().equals(reads.capture(e.getKey(),live));
    }
    boolean review(Slice slice) {
        check();result();
        if(checking==null){reviewView=reads.acquire.get();checking=reads.cells.entrySet().iterator();}
        while(checking.hasNext()) {
            if(!slice.more())return false;
            reads.charge(1);slice.meter().charge(1);
            if(!unchanged(checking.next(),reviewView))throw new CancellationException("世界、选区、实体或蒙版已变化");
        }
        return true;
    }
    public Result confirm(Changes shown,Stop stop) {
        reads.client();
        if(consumed)return Result.ALREADY_SENT;
        if(shown==null||shown!=answer||!stamp.equals(shown.stamp()))return Result.STALE;
        if(shown.changed().isEmpty())return Result.EMPTY;
        consumed=true;
        if(stop.cancelled())return Result.CANCELLED;
        if(!valid.getAsBoolean())return Result.DENIED;
        if(!reads.sameSize())return Result.STALE;
        reads.registry.checkLive();
        // Native selection and mask instances have no trustworthy atomic revision.
        // Compare membership, BOTH filters, entity safety and raw state in this turn.
        var live=reads.acquire.get();
        long cost=(long)reads.cells.size()+nativeRows.size();
        charge(cost);
        for(var e:reads.cells.entrySet()){
            if(stop.cancelled())return Result.CANCELLED;
            if(!unchanged(e,live))return Result.STALE;
        }
        for(var e:nativeRows.entrySet()){
            P p=e.getKey();var next=e.getValue();
            if((!job.original().at(p).writable()&&(terrain==null||!terrain.authorized(p,shown.changed().get(p))))
                ||!reads.cell(p).member()||!live.mask(p)
                ||next.method_31709()||live.protectedData(p,next)
                ||!next.equals(reads.resolve(p,shown.changed().get(p))))return Result.STALE;
            if(!reads.s.freeze&&!live.stable(p,next,q->nativeRows.getOrDefault(q,live.state(q))))return Result.STALE;
        }
        if(stop.cancelled())return Result.CANCELLED;
        if(!valid.getAsBoolean()||!reads.sameSize())return Result.STALE;
        submit.accept(Collections.unmodifiableMap(nativeRows));
        return Result.SENT;
    }
    static void send(ChunkedBlockRegion region,int size,String label) {
        require(size>0&&size<=SmoothStroke.MAX_CHANGES&&region.count()==size,"预览和提交数量不符");
        RegionHelper.pushBlockRegionChange(region,label);
    }
}
