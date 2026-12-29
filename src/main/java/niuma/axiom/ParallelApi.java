package niuma.axiom;

import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.function.*;
import com.moulberry.axiom.tools.Tool;
import static niuma.axiom.SmoothStroke.P;
import static niuma.axiom.SmoothSettings.*;

/** P1 contracts, internal to niuma_axiom_tools. No world, UI registration or network code. */
final class ParallelApi {
    private ParallelApi() {}
    static final int VERSION=1;
    enum Slot { A,B,C,D,E,F,G,H }
    enum Direction { BOTH,UP,DOWN }
    enum Result { SENT,EMPTY,STALE,DENIED,CANCELLED,INVALID,ALREADY_SENT }
    enum Event { PRESS,RELEASE,MOVE,CONFIRM,CANCEL,CLEAR,DESELECT,WORLD_CHANGE }
    record Stamp(String dimension,long world,long tool,long settings,long mask,long selection,long reads) {
        Stamp {Objects.requireNonNull(dimension);}
    }
    record Fragment(Slot slot,int version,Map<String,String> fields) {
        Fragment {
            Objects.requireNonNull(slot);
            require(version==VERSION,"不支持的片段版本");
            fields=Map.copyOf(fields);
        }
        static Fragment off(Slot s){return new Fragment(s,VERSION,Map.of());}
    }
    record Options(Map<Slot,Fragment> fragments) {
        Options {
            fragments=Map.copyOf(fragments);
            fragments.forEach((k,v)->require(k==v.slot(),"片段归属不符"));
        }
        Fragment get(Slot s){return fragments.getOrDefault(s,Fragment.off(s));}
    }
    record Params(long seed,Algorithm algorithm,Domain domain,int radius,boolean center,
                  boolean edge,boolean cross,boolean freeze,Offset offset,boolean convertHeight,
                  double k,double sigma,double sigmaSpace,double sigmaIndex,double mix,double jitter) {
        static Params of(SmoothSettings s){
            return new Params(s.seed,s.algorithm,s.domain,s.radius,s.center,s.edge,s.cross,s.freeze,
                s.offset,s.convertHeight,s.k,s.sigma,s.sigmaSpace,s.sigmaIndex,s.mix,s.jitter);
        }
    }
    // Column names are actual serialized property names. Key.id is the canonical spec/group ID.
    record Row(Map<String,String> values,Double weight) {
        Row {
            values=Map.copyOf(values);
            require(weight==null||(weight>=0&&weight<=1e12),"权重越界");
        }
        double w(){return weight==null?1:weight;}
    }
    record Key(String id,List<String> columns,List<Row> rows,boolean bool,double threshold,
               double height,Occurrence occurrence,boolean ring,Direction direction) {
        Key {
            columns=List.copyOf(columns); rows=List.copyOf(rows);
            var names=Set.copyOf(columns);
            require(!names.isEmpty()&&names.size()==columns.size()&&!rows.isEmpty()&&rows.size()<=65536,"列或行无效");
            for(Row row:rows)require(names.equals(row.values.keySet()),"行缺列或多列");
            require(!ring||(!bool&&direction==Direction.BOTH),"循环与布尔或单向冲突");
            require(!bool||(columns.size()==1&&rows.size()==2&&!rows.get(0).equals(rows.get(1))
                &&rows.stream().allMatch(r->r.weight==null)),"布尔行无效");
            require(threshold>=0&&threshold<=1&&Math.abs(height)<=1e6,"阈值或高度无效");
            Objects.requireNonNull(id); Objects.requireNonNull(occurrence); Objects.requireNonNull(direction);
        }
        static Key single(Spec spec,Rule rule) {
            rule.validate(spec);
            return new Key(spec.key,List.of(spec.name),rule.items.stream()
                .map(i->new Row(Map.of(spec.name,i.value()),i.weight())).toList(),
                spec.bool(),rule.threshold,rule.height,rule.occurrence,false,Direction.BOTH);
        }
    }
    record State(String block,Map<String,String> values) {
        State { Objects.requireNonNull(block); values=Map.copyOf(values); }
    }
    // Empty reason = valid. Unknown locations must be closed, never inferred to be air.
    record Site(State state,boolean target,boolean air,String reason) {
        Site {
            Objects.requireNonNull(reason);
            require(!reason.isEmpty()||(state!=null&&!air),"样本未验证");
        }
        boolean valid(){return reason.isEmpty();}
        boolean writable(){return target&&valid();}
        static final Site UNKNOWN=new Site(null,false,false,"UNLOADED");
    }
    interface Read { Site at(P p); }
    record Snapshot(Stamp stamp,List<P> targets,Map<P,Site> cells) implements Read {
        Snapshot {
            targets=List.copyOf(targets); cells=Map.copyOf(cells);
            require(targets.size()<=SmoothStroke.MAX_POINTS && cells.size()<=SmoothStroke.MAX_READS,"快照超限");
            var ids=Set.copyOf(targets);
            require(ids.size()==targets.size(),"目标未去重");
            for(P p:targets)require(cells.containsKey(p)&&cells.get(p).target,"缺目标");
            for(var e:cells.entrySet())require(!e.getValue().target||ids.contains(e.getKey()),"范围不一致");
            Objects.requireNonNull(stamp);
        }
        public Site at(P p){return cells.getOrDefault(p,Site.UNKNOWN);}
    }
    record Job(Snapshot original,Params base,List<Key> keys,Options options) {
        Job {
            keys=List.copyOf(keys);
            var seen=new HashSet<String>();
            for(var key:keys) {
                require(seen.add(key.id),"键重复");
                require(!(key.ring&&base.convertHeight&&base.offset==Offset.Y&&key.height!=0),"循环与高度换算冲突");
            }
        }
    }
    interface Stop {
        boolean cancelled();
        default void check(){if(cancelled())throw new CancellationException("本次操作已取消或过期");}
    }
    interface Meter { void charge(long operations); }
    record Slice(long untilNanos,Stop stop,Meter meter) {
        boolean more(){stop.check();return System.nanoTime()<untilNanos;}
    }
    interface Step<T> extends AutoCloseable {
        boolean advance(Slice slice);
        T result();
        default void close(){}
    }
    record Progress(long finished,long total,String stage) {}
    record Estimate(long targets,long keys,long taps,long extraPerRound,boolean stochastic) {}
    record Frame(Job job,int round,Read previous) {
        Frame {require(round>=1,"轮次从 1 开始");}
        long salt(String block,String keyName) {
            long first=SmoothKernel.salt(job.base.seed,job.original.stamp.dimension,block,keyName);
            return round==1?first:SmoothKernel.salt(first,"round",Integer.toString(round));
        }
    }
    record Diagnostic(P pos,String key,State before,State after,Integer originalIndex,
                      Double continuous,Integer finalIndex,Long validSamples,String reason) {
        Diagnostic {Objects.requireNonNull(pos);Objects.requireNonNull(key);Objects.requireNonNull(reason);}
    }
    // Sparse results are relative to the original snapshot, never to a partially completed round.
    record Changes(Stamp stamp,Map<P,State> changed,List<Diagnostic> points,Map<String,Long> counts) {
        Changes {
            Objects.requireNonNull(stamp);changed=Map.copyOf(changed);points=List.copyOf(points);counts=Map.copyOf(counts);
            require(changed.size()<=SmoothStroke.MAX_CHANGES,"变更超限");
        }
    }
    record Round(int number,Changes result) {Round {require(number>=1,"轮次错误");}}
    interface OneRound { Step<Round> begin(Frame input); }
    interface Iterations { Step<Round> run(Job job,Estimate size,OneRound single,Consumer<Progress> progress); }

    // F supplies serialization, the caller supplies target-specific validation. No Cartesian expansion.
    interface Legal { boolean accepts(State state,Map<String,String> completeRow); }
    record Index(int value,String reason) {boolean found(){return value>=0&&reason.isEmpty();}}
    interface Codec {
        Index encode(Key key,State state);
        Optional<Row> decode(Key key,State target,int index,Legal legal);
    }
    interface Bindings extends Codec {
        List<Key> plan(List<Key> singles,Fragment settings,Legal legal,List<State> schemas);
    }
    record Rights(boolean read,boolean write,boolean output,String reason) {}
    record Pick(double continuous,int index,String reason) {boolean selected(){return index>=0&&reason.isEmpty();}}
    record Draw(double jitter,double choice) {
        static Draw of(Frame f,P p,String block,String keyName) {
            long salt=f.salt(block,keyName);
            return new Draw(SmoothKernel.random(salt,p.x(),p.y(),p.z(),0x4a4954L),
                SmoothKernel.random(salt,p.x(),p.y(),p.z(),0x5049434bL));
        }
    }
    record Query(Frame frame,P center,Key key,int current) {}
    interface Policy {
        Rights rights(Query q,P pos,Site original,Site previous,int index);
        boolean candidate(Query q,int index);
        Pick finish(Query q,Pick proposal);
    }
    record Sample(P pos,int index,SmoothKernel.Tap tap) {}
    interface Neighborhood {
        Step<List<Sample>> scan(Query q,Codec codec,Policy rules);
    }
    interface Indices {
        Pick solve(Query q,List<Sample> samples,IntPredicate eligible,Draw random);
    }

    // D and H use the same preview / confirmation boundary. G receives no Commit.
    interface Selection {
        long size();
        boolean contains(P p);
        Iterator<P> positions();
    }
    interface Plan { Step<Changes> preview(Stamp stamp,List<P> targets,Consumer<Progress> progress); }
    interface Commit { Result confirm(Changes shown,Stop stop); }
    interface Area {
        Step<List<P>> targets(Stamp stamp,Selection selection,Read view);
        Step<Changes> preview(Stamp stamp,List<P> targets,Plan plan,Consumer<Progress> progress);
        Result apply(Changes shown,Stop stop,Commit gate);
        void cancel();
    }
    interface Surface {
        boolean visible(P p);
        void mark(P p,int argb,String symbol);
        void model(P p,State state);
        void text(String label);
    }
    interface Layer {
        void draw(Job job,Changes shown,String key,P hovered,Surface surface);
        void clear();
    }
    record Input(Event event,Stamp stamp,P hit,boolean overWorld,boolean editing) {}
    interface LocalUi {
        void render(Fragment value,Consumer<Fragment> propose,Consumer<String> warn);
        default boolean input(Input e){return false;}
        default void reset(){}
    }
    interface SettingsPart {
        Fragment save();
        void validate(Fragment draft);
        void load(Fragment checked);
    }
    record GradientPath(List<P> controls,Fragment settings) {
        GradientPath {controls=List.copyOf(controls);require(settings.slot==Slot.H,"渐变设置归属错误");}
    }
    interface GradientHost {
        Stamp current();
        Stop stop(Stamp expected);
        Step<Changes> preview(Stamp stamp,List<P> targets,GradientPath path,
                              SmoothSettings frozen,Gradient mapper,Consumer<Progress> progress);
        Commit gate();
        Layer overlay();
        void clear();
    }
    interface Gradient {
        OptionalDouble map(GradientPath path,P point);
        Pick choose(Query q,double normalized,IntPredicate eligible,Draw random);
        Tool create(GradientHost host);
    }
}
