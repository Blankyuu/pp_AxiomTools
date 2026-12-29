package niuma.axiom;

import java.util.*;
import net.minecraft.*;
import static niuma.axiom.SmoothSettings.*;
import static niuma.axiom.SmoothKernel.*;

/** Single-owner (client/render thread) stroke. No game access from the geometry worker. */
final class SmoothStroke {
 record P(int x,int y,int z){
  // The default record hash (31*x+y)*31+z clusters 3D grids in JDK immutable maps.
  // Position hashing is separate from the original deterministic Draw channels.
  @Override public int hashCode(){
   int h=x*0x8da6b343 + y*0xd8163841 + z*0xcb1ab31f;
   h=(h^(h>>>16))*0x7feb352d;
   h=(h^(h>>>15))*0x846ca68b;
   return h^(h>>>16);
  }
  class_2338 pos(){return new class_2338(x,y,z);}
  P plus(Tap t){return new P(x+t.x(),y+t.y(),z+t.z());}
 }
 interface Access {
  /** null means unloaded or out of build height, never a request to load. */
  class_2680 state(P p);
  boolean mask(P p);
  default Access fresh(){return this;}
  boolean protectedData(P p,class_2680 state);
  boolean stable(P p,class_2680 state,java.util.function.Function<P,class_2680> read);
 }
 interface Output {
  void clear();
  void preview(P pos,class_2680 state);
  void submit(int size);
 }
 enum Reason {
  MASK("蒙版或选区排除"),TYPE("空气或未选择类型"),MISSING("缺少属性"),OMITTED("当前值未列入"),
  ALONE("没有有效邻居"),ZERO("候选权重为零"),DISABLED("整键权重为零"),ILLEGAL("无合法候选"),
  COMBINATION("属性组合非法"),DATA("方块实体或自定义数据"),UNLOADED("区块未加载或高度越界"),
  WORLD("世界状态已变"),SAME("结果相同"),SHAPE("关闭冻结后邻接不稳定或无法验证");
  final String label;Reason(String label){this.label=label;}
 }
 static final class Stats {
  int scanned,valid,changed;
  Map<String,Long> diagnostics=Map.of();
  long estimate;
  final EnumMap<Reason,Integer> details=new EnumMap<>(Reason.class);
  void add(Reason r){details.merge(r,1,Integer::sum);}
  int skipped(){return Math.max(0,scanned-changed);}
  String noChange(){
   if(scanned==0)return "笔刷未采集到方块，请对准目标重试";
   if(valid==0){
    for(var r:List.of(Reason.MASK,Reason.DATA,Reason.UNLOADED))if(details.containsKey(r))return r.label;
    return "笔刷内没有选中的方块类型";
   }
   for(var r:List.of(Reason.COMBINATION,Reason.SHAPE,Reason.ILLEGAL,Reason.ZERO,Reason.OMITTED,
     Reason.ALONE,Reason.MISSING,Reason.DISABLED))if(details.containsKey(r))return "未修改 · "+r.label;
   return "平滑结果与原状态相同";
  }
 }
 record Binding(class_2769 prop,Comparable[] legal,long salt){}
 static final class Plan {
  final Spec spec;final Rule rule;
  final Map<class_2248,Binding> bindings=new IdentityHashMap<>();
  final Map<String,Integer> indices;
  final IdentityHashMap<class_2680,Integer> cached=new IdentityHashMap<>();
  final boolean zero;
  Plan(Spec spec,Rule rule,long seed,String dim){
   this.spec=spec;this.rule=rule;indices=rule.mapping();zero=rule.total()==0;
   spec.properties.forEach((b,p)->{
    String id=Presets.key(b);
    var domain=new HashSet<>(spec.owners.get(id));
    var legal=new Comparable[rule.items.size()];
    for(int i=0;i<legal.length;i++){
     var v=rule.items.get(i).value();
     if(domain.contains(v))legal[i]=p.method_11900(v).orElseThrow();
    }
    bindings.put(b,new Binding(p,legal,salt(seed,dim,id,spec.name)));
   });
  }
  int index(class_2680 state){
   Integer hit=cached.get(state);
   if(hit!=null)return hit;
   Binding b=bindings.get(state.method_26204());
   int i=b==null?-1:indices.getOrDefault(b.prop.method_11901(state.method_11656().get(b.prop)),-1);
   cached.put(state,i);return i;
  }
 }
 record Cell(class_2680 state,Reason excluded){}
 static final long WARNING=20_000_000L,MAX_WORK=200_000_000L;
 static final int MAX_POINTS=250_000,MAX_READS=600_000,MAX_CHANGES=100_000;
 final SmoothSettings s;
 final Access access; final Output out;
 final SmoothKernel kernel;
 final SmoothKernel.Accumulator acc;
 final List<Plan> plans=new ArrayList<>();
 final Set<class_2248> targets=Collections.newSetFromMap(new IdentityHashMap<>());
 final Map<P,Cell> snapshot=new HashMap<>();
 final Map<P,Integer> brush=new HashMap<>();
 final List<P> path=new ArrayList<>();
 final Map<P,class_2680> changes=new LinkedHashMap<>();
 final Thread owner=Thread.currentThread();
 Stats stats=new Stats();
 int limit,cursor;
 boolean released,cancelled,submitted,shown,extended;
 boolean limited;
 private int batchStart=-1,accepted;
 private final NavigableSet<Integer> ends=new TreeSet<>();
 void beginBatch(){
  mainThread();
  if(!limited){batchStart=path.size();if(batchStart>0)ends.add(batchStart);}
 }
 void accepted(int n){accepted=n;ends.add(n);}
 private void trim(int n){
  while(path.size()>n)brush.remove(path.removeLast());
  ends.tailSet(n,false).clear();
 }
 String limitNote(){return limited?"已达上限 · 停止扩大 · 保留 "+path.size()+" 格 · ":"";}
 boolean fallback(NatLimit e,int attempted){
  mainThread();
  if(cancelled||submitted)return false;
  int n=accepted>0&&accepted<attempted?accepted:Optional.ofNullable(ends.floor(attempted/2)).orElse(0);
  if(n==0&&ends.lower(attempted)!=null)n=ends.first();
  if(n==0)n=attempted/2;
  if(n==0){cancel("单格计算也超出预算 · "+e.getMessage());return false;}
  trim(n);limited=true;shown=false;cursor=limit=0;job=null;check=null;
  stats=new Stats();changes.clear();out.clear();return true;
 }
 String message="";
 Iterator<Map.Entry<P,Cell>> check;
 SmoothStroke(SmoothSettings settings,String dimension,Access access,Output out){
  this(settings,dimension,access,out,false);
 }
 SmoothStroke(SmoothSettings settings,String dimension,Access access,Output out,boolean extension){
  this.s=settings.snapshot();this.access=access;this.out=out;
  if(extension){
   // Only path/geometry and lifecycle are shared. F validates the effective group
   // weights, which need not match the single-column weights they replace.
   extended=true;kernel=null;acc=null;return;
  }
  targets.addAll(s.catalog.blocks.values());
  long slots=0;
  for(var e:s.rules.entrySet())if(e.getValue().enabled)
   slots+=(long)e.getValue().items.size()*s.catalog.specs.get(e.getKey()).owners.size();
  require(slots<=2_000_000L,"状态映射过大，请减少目标、属性或重复值");
  kernel=new SmoothKernel(s);acc=kernel.new Accumulator();
  s.rules.forEach((key,r)->{if(r.enabled)plans.add(new Plan(s.catalog.specs.get(key),r,s.seed,dimension));});
  require(!plans.isEmpty()&&plans.stream().anyMatch(p->!p.zero),"请勾选至少一个权重有效的属性");
 }
 static long cost(long count,int keys,int samples){return count*keys*samples;}
 private void mainThread(){if(Thread.currentThread()!=owner)throw new IllegalStateException("不允许异步读取世界");}
 void add(int x,int y,int z){
  mainThread();
  if(released||cancelled||submitted||limited)return;
  P p=new P(x,y,z);
  if(brush.containsKey(p))return;
  if(path.size()>=MAX_POINTS||!extended&&cost(path.size()+1L,plans.size(),kernel.taps.length)>MAX_WORK){
   if(batchStart>0)trim(batchStart);
   limited=true;
   if(!extended)stats.estimate=cost(path.size(),plans.size(),kernel.taps.length);
   if(path.isEmpty())cancel("单格计算也超出预算，请缩小邻域");
   return;
  }
  brush.put(p,path.size());
  path.add(p);shown=false;
  if(!extended)stats.estimate=cost(path.size(),plans.size(),kernel.taps.length);
 }
 void cancel(String why){
  mainThread();if(submitted||cancelled)return;
  cancelled=true;message=why;changes.clear();out.clear();stats.changed=0;
 }
 void release(){mainThread();released=true;}
 boolean complete(){return cursor==path.size()&&limit==cursor&&job==null;}
 Cell cell(P p){
  var old=snapshot.get(p);if(old!=null)return old;
  if(snapshot.size()>=MAX_READS)throw new NatLimit("读取快照达到上限");
  class_2680 state=access.state(p);
  Reason excluded=null;
  if(state==null)excluded=Reason.UNLOADED;
  else if(state.method_26215()||!targets.contains(state.method_26204()))excluded=Reason.TYPE;
  else if(state.method_31709()||access.protectedData(p,state))excluded=Reason.DATA;
  else if(!access.mask(p))excluded=Reason.MASK;
  var c=new Cell(state,excluded);snapshot.put(p,c);return c;
 }
 private void beginPass(){
  if(!s.edge&&limit>0){
   // An expanded restricted brush admits new samples for earlier centers.
   out.clear();changes.clear();cursor=0;stats=new Stats();
  }
  limit=path.size();stats.estimate=cost(limit,plans.size(),kernel.taps.length);
 }
 private Job job;
 /** Each job is resumable even in the middle of one radius-8 property. */
 final class Job {
  final P p;final class_2680 source;
  final Map<class_2769,Comparable> edits=new LinkedHashMap<>();
  int key,tap,ip;Binding binding;
  Job(P p,class_2680 source){this.p=p;this.source=source;}
  boolean advance(long until){
   while(key<plans.size()){
    if(System.nanoTime()>=until)return false;
    Plan plan=plans.get(key);
    if(tap==0){
     binding=plan.bindings.get(source.method_26204());
     if(binding==null){stats.add(Reason.MISSING);key++;continue;}
     if(plan.zero){stats.add(Reason.DISABLED);key++;continue;}
     ip=plan.index(source);
     if(ip<0){stats.add(Reason.OMITTED);key++;continue;}
     acc.start(ip,plan.rule,plan.spec);
    }
    while(tap<kernel.taps.length){
     if((tap&31)==0&&System.nanoTime()>=until)return false;
     Tap t=kernel.taps[tap++]; P q=p.plus(t);
     if(!s.edge&&brush.getOrDefault(q,Integer.MAX_VALUE)>=limit)continue;
     Cell sample=cell(q);if(sample.excluded!=null)continue;
     if(!s.cross&&sample.state.method_26204()!=source.method_26204())continue;
     int iq=plan.index(sample.state);
     if(iq>=0)acc.add(t,iq);
    }
    if(!acc.neighbor)stats.add(Reason.ALONE);
    else{
     double t=acc.continuous(binding.legal.length,random(binding.salt,p.x,p.y,p.z,0x4a4954L));
     int n=choose(plan.rule,plan.spec.bool(),binding.legal,t,random(binding.salt,p.x,p.y,p.z,0x5049434bL));
     if(n<0)stats.add(n==-1?Reason.ILLEGAL:Reason.ZERO);
     else if(!binding.legal[n].equals(source.method_11656().get(binding.prop)))edits.put(binding.prop,binding.legal[n]);
    }
    tap=0;key++;
   }
   apply();return true;
  }
  void apply(){
   if(edits.isEmpty()){stats.add(Reason.SAME);return;}
   class_2680 result=source;
   try{
    var expected=new HashMap<>(source.method_11656());expected.putAll(edits);
    // All properties were computed against source. Apply in canonical order, then
    // compare every key (including unselected keys) before exposing any output.
    for(var e:edits.entrySet())result=(class_2680)result.method_11657(e.getKey(),e.getValue());
    if(result==null||result.method_26215()||result.method_26204()!=source.method_26204()
      ||!expected.equals(result.method_11656())){stats.add(Reason.COMBINATION);return;}
   }catch(RuntimeException bad){stats.add(Reason.COMBINATION);return;}
   if(source.equals(result)){stats.add(Reason.SAME);return;}
   if(result.method_31709()||access.protectedData(p,result)){stats.add(Reason.DATA);return;}
   if(!s.freeze&&!access.stable(p,result,q->cell(q).state)){stats.add(Reason.SHAPE);return;}
   if(changes.size()>=MAX_CHANGES)throw new NatLimit("修改数达到上限");
   changes.put(p,result);out.preview(p,result);stats.changed++;
  }
 }
 void calculate(long until){
  mainThread();
  if(cancelled||submitted||complete())return;
  if(cursor==limit&&job==null)beginPass();
  while(cursor<limit&&System.nanoTime()<until){
   if(job==null){
    P p=path.get(cursor);Cell c=cell(p);stats.scanned++;
    if(c.excluded!=null){stats.add(c.excluded);cursor++;continue;}
    stats.valid++;
    if(s.mix==0){stats.add(Reason.SAME);cursor++;continue;}
    job=new Job(p,c.state);
   }
   if(!job.advance(until))return;
   cursor++;job=null;
  }
 }
 void displayed(){mainThread();if(complete()){shown=true;accepted(path.size());}}
 private boolean unchanged(Access fresh,P p,Cell c){
  class_2680 state=fresh.state(p);
  if(!Objects.equals(c.state,state))return false;
  if(state==null||c.excluded==Reason.TYPE)return true;
  if(state.method_31709()||fresh.protectedData(p,state))return c.excluded==Reason.DATA;
  return fresh.mask(p)?c.excluded==null:c.excluded==Reason.MASK;
 }
 private void conflict(){stats.add(Reason.WORLD);cancel("世界、区块、实体或蒙版变化，整笔取消");}
 /** Never submit a partial pass. Final write-set guard and dispatch share one client turn. */
 void commit(long until){
  mainThread();
  if(!released||!complete()||!shown||cancelled||submitted)return;
  if(changes.isEmpty()){cancel(s.mix==0?"混合强度为 0":stats.noChange());return;}
  if(check==null)check=snapshot.entrySet().iterator();
  Access live=access.fresh();
  while(check.hasNext()){
   if(System.nanoTime()>=until)return;
   var e=check.next();if(!unchanged(live,e.getKey(),e.getValue())){conflict();return;}
  }
  // The source mask and read-only border can change after an earlier slice.
  live=access.fresh();
  for(var e:snapshot.entrySet())if(!unchanged(live,e.getKey(),e.getValue())){conflict();return;}
  for(var e:changes.entrySet())if(e.getValue().method_31709()||live.protectedData(e.getKey(),e.getValue())){conflict();return;}
  out.submit(changes.size());submitted=true;message=limitNote()+"已交给 Axiom 历史记录";
 }
}
