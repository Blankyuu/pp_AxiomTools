package niuma.axiom;

import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import static niuma.axiom.ParallelApi.*;
import static niuma.axiom.SmoothSettings.*;
import static niuma.axiom.SmoothStroke.P;

/** One client-thread calculation. The caller owns all world access, rendering and commits. */
final class NatEngine implements Step<Changes> {
    private final Thread owner = Thread.currentThread();
    private final NatFRegistry registry;
    private final NatFBindings bindings;
    private final SmoothSettings frozen;
    private final Snapshot snapshot;
    private final Options options;
    private final Set<P> anchors;
    private final long brushVolume;
    private final BiFunction<P,State,String> guard;
    private final GradientPath path;
    private final Consumer<Progress> progress;
    private final NatANeighborhood neighborhood = new NatANeighborhood();
    private final Map<String,Key> byId = new HashMap<>();
    private long work;
    private Stop stop;
    private Step<List<Key>> preparing;
    private Step<Round> iterations;
    private NatHPlan gradient;
    private final int coreSize;
    private NatEIndices indices;
    private NatBPolicy policy;
    private Job job;
    private Changes ready;
    final Map<P,Overflow> overflow=new LinkedHashMap<>();
    record Overflow(boolean remove,Key key,Map<String,String> carry,Map<String,Integer> remainder) {
        Overflow(boolean remove,Key key,Map<String,String> carry){this(remove,key,carry,Map.of());}
    }
    boolean gradient(){return path!=null;}
    boolean core(P p){return gradient!=null&&gradient.core(p);}
    boolean layerEdits(){
        return modifiers.vertical()&&job.keys().stream().anyMatch(k->k.columns().contains("layers"));
    }
    // Packing is an edit, not a shortcut around a key's native domain or policy.
    boolean canPack(P p,State desired){
        if(!modifiers.remove()||job.keys().size()!=1)return false;
        var key=job.keys().getFirst();
        var site=snapshot.at(p);
        if(!site.writable()||key.ring()||!key.columns().equals(List.of("layers"))||
           key.direction()!=Direction.BOTH||!bindings.enabled(key))return false;
        var old=bindings.center(key,site.state());
        if(!old.found())return false;
        var q=new Query(new Frame(job,1,snapshot),p,key,old.value());
        if(!policy.rights(q,p,site,site,old.value()).write())return false;
        if(desired.equals(NatVertical.AIR))return true;
        var idx=bindings.center(key,desired);
        return idx.found()&&policy.candidate(q,idx.value())&&
            remaining(key.id(),site.state(),idx.value()).map(r->
                desired.values().get("layers").equals(r.values().get("layers"))).orElse(false);
    }
    Optional<Row> remaining(String id,State dest,int i){
        var key=byId.get(id);
        if(key==null||i<0||i>=key.rows().size()||key.rows().get(i).w()<=0)return Optional.empty();
        return bindings.decode(key,dest,i,registry);
    }
    private final NatModifiers modifiers;
    boolean compatible(Key key,State state){return bindings.encode(key,state).found();}
    private boolean closed;

    NatEngine(NatFRegistry registry, SmoothSettings frozen, Snapshot snapshot, Options options,
              Set<P> anchors, long preparation, long brushVolume, BiFunction<P,State,String> guard,
              GradientPath path, Gradient mapper, Consumer<Progress> progress) {
        this(registry,frozen,snapshot,options,anchors,preparation,brushVolume,guard,path,mapper,progress,snapshot.targets().size());
    }
    NatEngine(NatFRegistry registry, SmoothSettings frozen, Snapshot snapshot, Options options,
              Set<P> anchors, long preparation, long brushVolume, BiFunction<P,State,String> guard,
              GradientPath path, Gradient mapper, Consumer<Progress> progress,int coreSize) {
        this.coreSize=coreSize;
        this.registry=registry;
        this.frozen=frozen;
        this.snapshot=snapshot;
        this.options=options;
        modifiers=NatModifiers.of(options.get(Slot.B));
        this.anchors=Set.copyOf(anchors);
        this.guard=Objects.requireNonNull(guard);
        this.path=path;
        this.progress=Objects.requireNonNull(progress);
        this.brushVolume=brushVolume;
        require(preparation>=0 && preparation<=SmoothStroke.MAX_WORK,"预处理超出预算");
        require(brushVolume>=0 && brushVolume<=NatLimit.BOX,"笔刷包围盒超限");
        require((path==null && mapper==null) || (path!=null && mapper instanceof NatHGradient),
                "渐变路径或计算方式不匹配");
        if (path!=null) {
            for (var f : options.fragments().values())
                require(f.fields().isEmpty() || f.equals(path.settings()) ||
                    f.equals(modifiers.save())&&modifiers.direction()==Direction.BOTH,"渐变不能载入平滑选项");
            require(anchors.isEmpty(),"渐变不能沿用平滑锚点");
        } else require(options.get(Slot.H).fields().isEmpty(),"平滑不能载入渐变片段");
        work=preparation;
        registry.checkLive();
        bindings=new NatFBindings(registry);
        preparing=bindings.prepare(registry.singles,options.get(Slot.F),registry,registry.schemas);
    }

    /** Shared by settings/preset validation. The frame path uses resumable F.prepare instead. */
    static NatBSettings plan(NatFRegistry registry, SmoothSettings s, Options options) {
        registry.checkLive();
        var keys=new NatFBindings(registry).plan(registry.singles,options.get(Slot.F),registry,registry.schemas);
        return decorate(keys,Params.of(s),options);
    }

    private static NatBSettings decorate(List<Key> keys, Params base, Options options) {
        if(options.get(Slot.E).fields().isEmpty())
            keys=keys.stream().map(k->k.columns().size()<2?k:new Key(k.id(),k.columns(),k.rows(),k.bool(),
                k.threshold(),k.rows().size(),k.occurrence(),false,k.direction())).toList();
        var rings=new NatESettings(base,keys);
        rings.load(options.get(Slot.E));
        var b=new NatBSettings(rings.plan());
        b.load(options.get(Slot.B));
        return b;
    }

    private void begin(List<Key> planned) {
        var params=Params.of(frozen);
        var b=decorate(planned,params,options);
        require(b.keys().stream().anyMatch(bindings::enabled),"请勾选至少一个权重有效的属性或绑定组");
        job=new Job(snapshot,params,b.keys(),options);
        var rules=new HashMap<String,NatBSettings.Rule>();
        var layers=new HashSet<String>();
        boolean stochastic=params.jitter()!=0;
        for (var key : job.keys()) {
            byId.put(key.id(),key);
            rules.put(key.id(),b.rule(key.id()));
            Spec spec=registry.selected.get(key.id());
            if (key.height()!=0) layers.add(key.id());
            // Only integral, unmixed medians (or boolean thresholds) are known
            // deterministic. A chance equality of two stochastic rounds proves nothing.
            if (!key.bool() && key.rows().size()>1 && params.mix()!=0 && bindings.enabled(key)) {
                double shift=params.offset()!=Offset.OFF && params.convertHeight()?key.height():0;
                if (params.algorithm()!=Algorithm.Median || params.mix()!=1 || shift!=Math.rint(shift))
                    stochastic=true;
            }
        }
        policy=new NatBPolicy(job,rules,anchors);
        if (path!=null) {
            gradient=new NatHPlan(job,path,frozen,bindings,policy,registry,
                (p,before,after,freeze) -> guard.apply(p,after),progress,coreSize,overflow);
            return;
        }
        indices=new NatEIndices(layers);
        var cfg=NatANeighborhood.config(job);
        long targets=snapshot.targets().size();
        // A counts the scan, graph traversal and output. Surface checks are in preparation.
        // E then consumes each accepted sample and at most two median events.
        long perKey=cfg.maxWork() + (params.algorithm()==Algorithm.Median?3L:1L)*cfg.volume()+3;
        int width=registry.schemas.stream().mapToInt(s -> s.values().size()).max().orElse(0);
        long perRound=Math.multiplyExact(targets,2L+Math.max(0,width-1)/32);
        var estimate=new Estimate(targets,job.keys().size(),perKey,perRound,stochastic);
        var context=new NatCIterations.NatCContext(work,bindings.mappedSlots(),brushVolume,this::initialWrite);
        iterations=new NatCIterations().run(job,estimate,Pass::new,progress,context);
    }

    /** C checks net edits against the original, including the owner of each same-named column. */
    private boolean initialWrite(P pos,String column) {
        Site site=snapshot.at(pos);
        Key k=byId.get(bindings.owner(site.state().block(),column));
        if (k==null || !bindings.enabled(k)) return false;
        Index index=bindings.center(k,site.state());
        if (!index.found()) return false;
        var q=new Query(new Frame(job,1,snapshot),pos,k,index.value());
        return policy.rights(q,pos,site,site,index.value()).write();
    }

    private void client() {
        if (owner!=Thread.currentThread()) throw new IllegalStateException("请在客户端线程计算状态");
    }

    private void charge(Meter outer,long amount) {
        require(amount>=0,"工作量无效");
        NatLimit.check(amount<=SmoothStroke.MAX_WORK-work,"实际工作超过 2 亿次，请缩小范围");
        work+=amount;
        outer.charge(amount);
    }

    @Override public boolean advance(Slice input) {
        client();
        if (closed) throw new CancellationException("状态计算已关闭");
        try {
            stop=input.stop();
            stop.check();
            if (ready!=null) return true;
            var slice=new Slice(Math.min(input.untilNanos(),System.nanoTime()+NatCStep.FRAME_NANOS),
                    stop,n->charge(input.meter(),n));
            if (preparing!=null) {
                if (!preparing.advance(slice) || !slice.more()) return false;
                List<Key> keys=preparing.result();
                preparing.close();
                preparing=null;
                begin(keys);
            }
            if (!slice.more()) return false;
            if (gradient!=null) {
                if (!gradient.advance(slice)) return false;
                ready=gradient.result();
            } else {
                if (!iterations.advance(slice)) return false;
                ready=iterations.result().result();
            }
            stop.check();
            return true;
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    Job job() {
        client();
        if (job==null) throw new IllegalStateException("尚未完成属性规划");
        return job;
    }
    @Override public Changes result() {
        client();
        if (closed || ready==null) throw new IllegalStateException("计算已关闭或尚未完成");
        stop.check();
        return ready;
    }
    @Override public void close() {
        client();
        if (closed) return;
        closed=true;
        if (preparing!=null) preparing.close();
        if (iterations!=null) iterations.close();
        if (gradient!=null) gradient.close();
        preparing=null;iterations=null;gradient=null;ready=null;
    }

    /** No edits are ever visible to another center until C publishes a complete round. */
    private final class Pass implements Step<Round> {
        private final Frame frame;
        private final Map<P,State> net=new LinkedHashMap<>();
        private final List<Diagnostic> details=new ArrayList<>();
        private final List<Diagnostic> local=new ArrayList<>();
        private final Map<String,Long> counts=new HashMap<>();
        private final Map<String,String> edits=new LinkedHashMap<>();
        private int cursor,keyIndex,flush;
        private P pos;
        private Site original,previous;
        private Codec codec;
        private State after;
        private String veto;
        private Query q;
        private Integer oldIndex;
        private boolean zero;
        private Step<List<Sample>> scan;
        private NatEIndices.NatEStep solve;
        private Round done;

        Pass(Frame frame) { this.frame=frame;overflow.clear(); }
        Overflow pending;
        boolean conflict;
        private void count(String code) { counts.merge(code,1L,Long::sum); }

        private void start() {
            pos=snapshot.targets().get(cursor);
            original=snapshot.at(pos);
            previous=frame.previous().at(pos);
            if (previous.writable()) {
                count("valid");
                codec=bindings.forTarget(previous.state(),registry);
            } else count(previous.reason());
        }

        private void record(String reason, Double continuous, Integer chosen, Long hits) {
            if (!reason.isEmpty()) count("key_"+reason);
            if (details.size()+local.size()<SmoothStroke.MAX_CHANGES) {
                Key key=job.keys().get(keyIndex);
                local.add(new Diagnostic(pos,key.id(),original.state(),null,oldIndex,continuous,chosen,hits,reason));
            } else count("truncated");
            oldIndex=null;
            q=null;
            keyIndex++;
        }

        private void startKey() {
            Key key=job.keys().get(keyIndex);
            if (!previous.writable()) { record(previous.reason(),null,null,null);return; }
            Index before=bindings.center(key,original.state());
            if (!before.found()) { record(before.reason(),null,null,null);return; }
            oldIndex=before.value();
            Index now=original==previous?before:bindings.center(key,previous.state());
            if (!now.found()) { record(now.reason(),null,null,null);return; }
            int current=now.value();
            q=new Query(frame,pos,key,current);
            var access=policy.rights(q,pos,original,previous,current);
            if (!access.write()) { record(access.reason(),null,current,null);return; }
            if (!bindings.enabled(key)) { record("DISABLED",null,current,null);return; }
            if (job.base().mix()==0) { record("SAME",null,current,null);return; }
            scan=neighborhood.scan(q,codec,policy);
        }

        private boolean eligible(int i) {
            if (!policy.candidate(q,i)) {
                if (q.key().rows().get(i).w()==0) zero=true;
                return false;
            }
            return bindings.decode(q.key(),previous.state(),i,registry).isPresent();
        }

        private void scanned() {
            var samples=scan.result();
            scan.close();
            scan=null;
            Spec spec=registry.selected.get(q.key().id());
            Draw draw=Draw.of(frame,pos,previous.state().block(),spec==null?q.key().id():spec.name);
            zero=false;
            solve=indices.begin(q,samples,this::eligible,draw);
        }

        private void solved() {
            var proposal=solve.result();
            long samples=solve.validSamples;
            double raw=solve.unclamped;
            solve.close();solve=null;
            if (zero && proposal.reason().equals("ILLEGAL"))
                proposal=new Pick(proposal.continuous(),-1,"ZERO");
            Pick pick=policy.finish(q,proposal);
            if(pick.selected()&&Double.isFinite(raw)&&modifiers.vertical()&&!q.key().ring()){
                int last=q.key().rows().size()-1;
                if(raw<0&&modifiers.remove())offer(new Overflow(true,q.key(),Map.of()));
                if(raw>last&&modifiers.add()){
                    int excess=(int)Math.clamp(Math.ceil(raw-last)-1,0,last);
                    if(policy.candidate(q,excess))bindings.decode(q.key(),previous.state(),excess,registry)
                        .ifPresent(row->offer(new Overflow(false,q.key(),row.values())));
                }
            }
            // A finer native domain can map several states to one reference
            // index. A flat surface must not drift just from a round trip.
            if (pick.selected() && !(frozen.proportional && pick.index()==q.current())) {
                var row=bindings.decode(q.key(),previous.state(),pick.index(),registry)
                        .orElseThrow(()->new IllegalArgumentException("候选行已失效，请重新预览"));
                for (var edit : row.values().entrySet())
                    require(edits.putIfAbsent(edit.getKey(),edit.getValue())==null,"同一属性被重复写入");
            }
            boolean unknown=pick.reason().equals("ALONE") || pick.reason().equals("E_BALANCED");
            record(pick.reason(),unknown?null:pick.continuous(),pick.selected()?pick.index():q.current(),samples);
        }

        private void offer(Overflow next){
            if(pending==null)pending=next;
            else if(pending.remove()!=next.remove())conflict=true;
            else if(!next.remove()){
                var combined=new LinkedHashMap<>(pending.carry());combined.putAll(next.carry());
                pending=new Overflow(false,pending.key(),Map.copyOf(combined));
            }
        }
        private void merge() {
            veto="";
            after=previous.state();
            if (!previous.writable()) return;
            if (!edits.isEmpty()) {
                var candidate=NatFBindings.combine(previous.state(),edits,registry,Map.of());
                if (candidate.changed()) after=candidate.state();
                else if (!candidate.reason().equals("SAME")) veto=candidate.reason();
            }
            if (!original.state().equals(after) && veto.isEmpty())
                veto=Objects.requireNonNull(guard.apply(pos,after));
            // Any unsafe merged state discards this position as a whole, even
            // if a prior round changed it. Never expose an intermediate tuple.
            if (!veto.isEmpty()) { count(veto);after=original.state(); }
            if(conflict)count("VERTICAL_CONFLICT");
            else if(pending!=null&&veto.isEmpty())overflow.put(pos,pending);
            pending=null;conflict=false;
            if (!original.state().equals(after)) {
                NatLimit.check(net.size()<SmoothStroke.MAX_CHANGES,"修改超过十万，请缩小范围");
                net.put(pos,after);
            } else if (veto.isEmpty()) count("SAME");
        }

        private void flushDetail() {
            Diagnostic d=local.get(flush++);
            details.add(new Diagnostic(pos,d.key(),original.state(),after,d.originalIndex(),d.continuous(),
                    veto.isEmpty()?d.finalIndex():d.originalIndex(),d.validSamples(),
                    veto.isEmpty()?d.reason():veto));
        }

        @Override public boolean advance(Slice slice) {
            while (cursor<snapshot.targets().size() && slice.more()) {
                if (pos==null) {
                    slice.meter().charge(1);
                    start();
                } else if (scan!=null) {
                    if (!scan.advance(slice)) return false;
                    scanned();
                } else if (solve!=null) {
                    if (!solve.advance(slice)) return false;
                    solved();
                } else if (keyIndex<job.keys().size()) {
                    slice.meter().charge(1);
                    startKey();
                } else if (veto==null) {
                    slice.meter().charge(1);
                    merge();
                } else if (flush<local.size()) {
                    slice.meter().charge(1);
                    flushDetail();
                } else {
                    cursor++;keyIndex=flush=0;edits.clear();local.clear();
                    pos=null;codec=null;after=null;veto=null;
                }
            }
            if (cursor<snapshot.targets().size() || !slice.more()) return false;
            counts.put("scanned",(long)cursor);
            counts.put("changed",(long)net.size());
            counts.put("skipped",(long)cursor-net.size());
            done=new Round(frame.round(),new Changes(snapshot.stamp(),net,details,counts));
            return true;
        }
        @Override public Round result() { return Objects.requireNonNull(done); }
        @Override public void close() {
            if (scan!=null) scan.close();
            if (solve!=null) solve.close();
            scan=null;solve=null;done=null;
        }
    }
}
