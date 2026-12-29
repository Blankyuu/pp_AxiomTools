package niuma.axiom;

import java.util.*;
import java.util.function.Consumer;
import static niuma.axiom.ParallelApi.*;
import static niuma.axiom.SmoothSettings.require;
import static niuma.axiom.SmoothStroke.P;
import static niuma.axiom.NatHGradient.*;

/**
 * Optional P1 host-side calculation after selection, both masks, NBT and permissions have
 * been checked. Edge samples use the same frozen snapshot and commit checks.
 */
final class NatHPlan implements Step<Changes> {
    interface Guard {
        /** Empty only for a legal complete state, retained NBT and safe update behaviour. */
        String reject(P pos,State source,State result,boolean freeze);
    }
    private final Thread owner=Thread.currentThread();
    private final Frame frame;
    private final NatHGeometry geometry;
    private final SmoothSettings settings;
    private final Codec codec;
    private final Policy policy;
    private final Legal legal;
    private final Guard guard;
    private final Consumer<Progress> progress;
    private final Map<P,State> changed=new LinkedHashMap<>();
    private final List<Diagnostic> details=new ArrayList<>();
    private final Map<String,Long> counts=new TreeMap<>();
    private final List<Diagnostic> pointDetails=new ArrayList<>();
    private final Map<String,String> edits=new HashMap<>();
    private int cursor,keyIndex;
    private P pos;
    private State source;
    private NatHGeometry.Position location;
    private static final Map<Integer,List<P>> BALLS=new java.util.concurrent.ConcurrentHashMap<>();
    static List<P> offsets(SmoothSettings s){
        if(!s.edge)return List.of();
        return BALLS.computeIfAbsent(s.edgeXZ?-s.radius:s.radius,id->{
            var result=new ArrayList<P>();
            int r=Math.abs(id),h=id<0?0:r;
            for(int x=-r;x<=r;x++)for(int y=-h;y<=h;y++)for(int z=-r;z<=r;z++){
                int d=x*x+y*y+z*z;
                if(d>0&&d<=r*r)result.add(new P(x,y,z));
            }
            result.sort(Comparator.comparingInt(NatHPlan::squared));
            return List.copyOf(result);
        });
    }
    private static int squared(P d){return d.x()*d.x()+d.y()*d.y()+d.z()*d.z();}
    private final int coreSize;
    // Only successful first-pass picks can influence the exterior. Keep the
    // actual row (including duplicate occurrences), even on unchanged blocks.
    private final Map<P,double[]> seeds=new HashMap<>();
    private double[] indices;
    private final NatModifiers modifiers;
    private final Map<P,NatEngine.Overflow> overflow;
    private final Map<String,String> added=new HashMap<>();
    private final Map<String,Integer> lower=new HashMap<>();
    private Key addition,removal;
    private double raw;
    private final Set<P> interior=new HashSet<>();
    boolean core(P p){return interior.contains(p);}
    private int nearest;
    private final List<P> offsets;
    private int tap;
    private double sum,weight;
    static P neighbor(P p,P d){
        return new P(Math.addExact(p.x(),d.x()),Math.addExact(p.y(),d.y()),Math.addExact(p.z(),d.z()));
    }
    private Query query;
    private NatHPick pending;
    private Changes completed;
    private boolean closed;
    private long work;

    NatHPlan(Job job,GradientPath path,SmoothSettings frozen,Codec codec,Policy policy,
             Legal legal,Guard guard,Consumer<Progress> progress,int coreSize,Map<P,NatEngine.Overflow> overflow) {
        this.overflow=overflow;
        modifiers=NatModifiers.of(job.options().get(Slot.B));
        frame=new Frame(job,1,job.original());
        geometry=new NatHGeometry(path);
        settings=Objects.requireNonNull(frozen);
        offsets=offsets(settings);
        this.coreSize=coreSize;
        int exterior=job.original().targets().size()-coreSize;
        require(coreSize>=0&&exterior>=0&&(exterior==0||settings.edge),"渐变范围不匹配");
        this.codec=Objects.requireNonNull(codec);
        this.policy=Objects.requireNonNull(policy);
        this.legal=Objects.requireNonNull(legal);
        this.guard=Objects.requireNonNull(guard);
        this.progress=Objects.requireNonNull(progress);
        require(Params.of(frozen).equals(job.base()),"渐变参数与快照不一致");
        require(!job.keys().isEmpty(),"没有可用属性");
        long slots=0;
        var owned=new HashSet<String>();
        for (var k:job.keys()) {
            var spec=frozen.catalog.specs.get(k.id());
            var rule=frozen.rules.get(k.id());
            require(spec!=null && rule!=null && rule.enabled && Key.single(spec,rule).equals(k)
                    && owned.add(k.id()),"渐变只能使用已勾选的有序属性列表");
            slots+=((long)k.rows().size())*spec.owners.size();
            require(slots<=2_000_000L,"渐变状态映射超限");
        }
        require(frozen.rules.values().stream().filter(r->r.enabled).count()==owned.size(),"渐变缺少属性");
        long estimate=(long)job.original().targets().size()*(geometry.n+1L+3L*job.keys().size())
            +(long)exterior*offsets.size()*job.keys().size();
        NatLimit.check(estimate<=SmoothStroke.MAX_WORK,"渐变计算量超限");
        if (estimate>SmoothStroke.WARNING) progress.accept(new Progress(0,estimate,"渐变计算量较大"));
    }
    private void count(String reason){counts.merge(reason,1L,Long::sum);}
    private void add(Diagnostic d){
        if (details.size()<100_000) details.add(d);
        else count("H_DETAIL_LIMIT");
    }
    private void finishPoint(String reason,State after){
        if(indices!=null && (reason.isEmpty()||reason.equals("SAME")))seeds.put(pos,indices);
        if(reason.isEmpty()||reason.equals("SAME")){
            if(addition!=null&&removal!=null)count("VERTICAL_CONFLICT");
            else if(removal!=null)overflow.put(pos,new NatEngine.Overflow(true,removal,Map.of(),Map.copyOf(lower)));
            else if(addition!=null)overflow.put(pos,new NatEngine.Overflow(false,addition,Map.copyOf(added)));
        }
        added.clear();lower.clear();addition=removal=null;
        indices=null;
        if (!reason.isEmpty()) count(reason);
        if (pointDetails.isEmpty()) add(new Diagnostic(pos,"",source,after,null,null,null,null,reason));
        for (var d:pointDetails) {
            String why=d.reason().isEmpty()?reason:d.reason();
            Integer actual=why.isEmpty() || "SAME".equals(why) ? d.finalIndex() : d.originalIndex();
            add(new Diagnostic(pos,d.key(),source,after,d.originalIndex(),d.continuous(),actual,null,why));
        }
        pointDetails.clear();edits.clear();keyIndex=0;cursor++;pos=null;source=null;
    }
    private boolean begin(P p) {
        pos=p;
        if(modifiers.vertical()&&cursor<coreSize)interior.add(p);
        var site=frame.job().original().at(pos);
        source=site.state();
        if (!site.writable()) {finishPoint(site.valid()?"H_READ_ONLY":site.reason(),null);return false;}
        if (!(legal instanceof NatFRegistry r?r.block(source.block())!=null:settings.catalog.blocks.containsKey(source.block()))) {
            finishPoint("TYPE",null);return false;
        }
        if(cursor>=coreSize)return true;
        location=geometry.locate(pos,settings.offset!=SmoothSettings.Offset.OFF);
        if (location==null) {finishPoint("H_OUTSIDE",null);return false;}
        return true;
    }
    private void record(Key k,Integer old,Double at,Integer selected,String why){
        if (!why.isEmpty()) count("H_KEY_"+why);
        if (pointDetails.size()+details.size()<100_000)
            pointDetails.add(new Diagnostic(pos,k.id(),source,null,old,at,selected,null,why));
        else count("H_DETAIL_LIMIT");
        keyIndex++;pending=null;query=null;
    }
    // Only a coordinate offset can generate overflow. Keep the continuous
    // value until after XYZ attenuation and the exterior blend, before jitter.
    private double unbounded(Key key,double v){
        int last=key.rows().size()-1;
        if(last==0||key.bool()||key.height()==0)return Math.clamp(v,0,last);
        if(v<0&&!modifiers.remove())return 0;
        if(v>last&&!modifiers.add())return last;
        return v;
    }
    private double normalized(Key key,double v){
        int last=key.rows().size()-1;
        raw=unbounded(key,v);
        if(Math.abs(raw-Math.rint(raw))<=8*Math.ulp((double)last))raw=Math.rint(raw);
        return Math.clamp(raw/last,0,1);
    }
    private double adjusted(Key key){
        int last=key.rows().size()-1;
        raw=last*location.value();
        var mode=settings.offset;
        if(last==0||location.fixed()||mode==SmoothSettings.Offset.OFF)return location.value();
        double index=unbounded(key,raw+key.height()*location.dy());
        if(mode==SmoothSettings.Offset.XYZ)
            index=query.current()+(index-query.current())/(1+settings.k*location.distance2());
        return normalized(key,index);
    }
    private double outside(Key key,Slice slice){
        if(tap==0){sum=weight=0;nearest=Integer.MAX_VALUE;}
        int last=key.rows().size()-1;
        var mode=settings.offset;
        while(tap<offsets.size()){
            if((tap&15)==0&&!slice.more())return Double.NaN;
            var d=offsets.get(tap++);
            int d2=squared(d);
            if(d2>nearest)break;
            slice.meter().charge(1);
            P q=neighbor(pos,d);
            double[] rows=seeds.get(q);
            if(rows==null||Double.isNaN(rows[keyIndex]))continue;
            if(!settings.cross&&!frame.job().original().at(q).state().block().equals(source.block()))continue;
            double i=rows[keyIndex];
            double shifted=i+(mode==SmoothSettings.Offset.OFF?0:key.height()*d.y());
            double w=mode==SmoothSettings.Offset.Y?1+settings.k*Math.max(0,d.y()):1;
            nearest=d2;
            sum+=w*unbounded(key,shifted);weight+=w;
        }
        tap=0;
        if(weight==0||last==0)return -1;
        double u=1-Math.sqrt(nearest)/(settings.radius+1);
        double influence=u*u*(3-2*u);
        if(mode==SmoothSettings.Offset.XYZ)influence/=1+settings.k*nearest;
        double original=query.current();
        return normalized(key,original+(sum/weight-original)*influence);
    }
    private void startKey(Key key) {
        var spec=settings.catalog.specs.get(key.id());
        if (!(legal instanceof NatFRegistry r?r.owns(key.id(),source.block()):spec.owners.containsKey(source.block()))) {
            record(key,null,null,null,"MISSING");return;
        }
        var index=codec instanceof NatFBindings bindings?bindings.center(key,source):codec.encode(key,source);
        if (!index.found() || index.value()>=key.rows().size()) {
            record(key,null,null,null,index.reason().isEmpty()?"OMITTED":index.reason());return;
        }
        int old=index.value();
        require(settings.cross||Objects.equals(source.values().get(spec.name),key.rows().get(old).values().get(spec.name)),
                "当前属性与索引不一致");
        query=new Query(frame,pos,key,old);
        var site=frame.job().original().at(pos);
        var rights=policy.rights(query,pos,site,site,old);
        if (!rights.write()) {
            record(key,old,null,null,rights.reason().isEmpty()?"H_READ_ONLY":rights.reason());return;
        }
    }
    private boolean preparePick(Slice slice){
        var key=query.key();
        var spec=settings.catalog.specs.get(key.id());
        boolean outer=cursor>=coreSize;
        double value=outer?outside(key,slice):adjusted(key);
        if(Double.isNaN(value))return false;
        if(value<0){record(key,query.current(),null,null,"H_OUTSIDE");return true;}
        // The core already includes its jitter. Round the fade deterministically.
        Draw draw=outer?new Draw(.5,Math.nextDown(.5)):Draw.of(frame,pos,source.block(),spec.name);
        pending=new NatHPick(query,value,i->policy.candidate(query,i)
            && codec.decode(key,source,i,legal).isPresent(),draw);
        return true;
    }
    private void resolveKey(){
        var k=query.key();
        Pick p=pending.result();
        if (p.selected()) p=policy.finish(query,p);
        if (p.selected()) {
            int i=p.index();
            int last=k.rows().size()-1;
            if(raw<0&&modifiers.remove()){
                removal=k;
                lower.put(k.id(),(int)Math.clamp(last+1+Math.floor(raw),0,last));
            }else if(raw>last&&modifiers.add()){
                int excess=(int)Math.clamp(Math.ceil(raw-last)-1,0,last);
                if(k.rows().get(excess).w()>0&&policy.candidate(query,excess)){
                    var row=codec.decode(k,source,excess,legal);
                    if(row.isPresent()){addition=k;added.putAll(row.get().values());}
                }
            }
            if(cursor<coreSize&&coreSize<frame.job().original().targets().size()){
                if(indices==null){
                    int size=frame.job().keys().size();
                    NatLimit.check((seeds.size()+1L)*size<=SmoothStroke.MAX_WORK/10,"渐变外围索引过多，请缩小笔刷");
                    indices=new double[size];
                    Arrays.fill(indices,Double.NaN);
                }
                // Jitter may change the painted state, never an adjacent column's
                // decision to add or remove a block.
                indices[keyIndex]=raw<0||raw>last||modifiers.vertical()&&settings.jitter>0?raw:i;
            }
            if(cursor>=coreSize&&i==query.current()&&raw>=0&&raw<=last){
                record(k,i,p.continuous(),i,"");return;
            }
            require(i<k.rows().size() && k.rows().get(i).w()>0 && policy.candidate(query,i),
                "策略返回了不可写的渐变候选");
            var row=codec.decode(k,source,i,legal).orElseThrow(()->new IllegalArgumentException("渐变候选已失效"));
            var expected=k.rows().get(i);
            if(legal instanceof NatFRegistry registry)expected=registry.output(source.block(),expected);
            require(row.equals(expected),"属性解码与候选不一致");
            row.values().forEach((col,v)->require(source.values().containsKey(col)
                && edits.putIfAbsent(col,v)==null,"渐变属性缺失或重复写入"));
        }
        record(k,query.current(),p.continuous(),p.selected()?p.index():null,p.reason());
    }
    private void merge(){
        if (edits.isEmpty()) {finishPoint("H_NO_KEY",source);return;}
        var fields=new HashMap<>(source.values());
        fields.putAll(edits);
        State result=new State(source.block(),fields);
        if (source.equals(result)) {finishPoint("SAME",source);return;}
        String why=Objects.requireNonNull(guard.reject(pos,source,result,settings.freeze));
        if (!why.isEmpty()) {finishPoint(why,source);return;}
        NatLimit.check(changed.size()<SmoothStroke.MAX_CHANGES,"渐变修改超过十万，请缩小范围");
        changed.put(pos,result);
        count(cursor>=coreSize?"H_EDGE_CHANGED":"H_CORE_CHANGED");
        finishPoint("",result);
    }
    public boolean advance(Slice input){
        require(Thread.currentThread()==owner && !closed,"渐变计算已关闭或线程错误");
        input.stop().check();
        if (completed!=null) return true;
        var slice=new Slice(input.untilNanos(),input.stop(),n->{
            NatLimit.check(n>=0 && n<=SmoothStroke.MAX_WORK-work,"渐变工作量超限");
            work+=n;input.meter().charge(n);
        });
        var pts=frame.job().original().targets();
        var keys=frame.job().keys();
        while (cursor<pts.size() && slice.more()) {
            if (pos==null) {
                slice.meter().charge(geometry.n+1);
                if (!begin(pts.get(cursor))) continue;
            }
            if (keyIndex==keys.size()) {slice.meter().charge(1);merge();continue;}
            if (query==null) {
                slice.meter().charge(1);startKey(keys.get(keyIndex));
                if (query==null) continue;
            }
            if(pending==null&&!preparePick(slice))break;
            if(pending==null)continue;
            if (!pending.advance(slice)) break;
            resolveKey();
        }
        progress.accept(new Progress(cursor,pts.size(),cursor>=coreSize&&cursor<pts.size()?"计算外围过渡":"计算渐变"));
        input.stop().check();
        if (cursor==pts.size() && slice.more()) {
            counts.put("H_SCANNED",(long)cursor);
            counts.put("H_CHANGED",(long)changed.size());
            completed=new Changes(frame.job().original().stamp(),changed,details,counts);
        }
        return completed!=null;
    }
    public Changes result(){
        if (closed || completed==null) throw new IllegalStateException("渐变计算未完成或已失效");
        return completed;
    }
    public void close(){
        closed=true;completed=null;pending=null;query=null;
        changed.clear();details.clear();pointDetails.clear();edits.clear();counts.clear();seeds.clear();interior.clear();
    }
}
