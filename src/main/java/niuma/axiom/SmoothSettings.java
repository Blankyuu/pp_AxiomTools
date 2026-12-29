package niuma.axiom;

import java.util.*;
import net.minecraft.*;

/** Serialized settings contain no game objects. Specs are rebuilt against the live registry. */
final class SmoothSettings {
 enum Algorithm {Box,Gaussian,Median,Bilateral,Binomial,Triangle}
 enum Offset {OFF,Y,XYZ}
 enum Domain {CUBE,SPHERE}
 enum Occurrence {FIRST,MIDDLE,LAST}
 enum Kind {INTEGER,ENUM,BOOLEAN,OTHER}
 record Item(String value,Double weight) {
  double w(){return weight==null?1:weight;}
 }
 static final class Rule {
  boolean enabled;
  double height, threshold=.5;
  Occurrence occurrence=Occurrence.FIRST;
  ArrayList<Item> items=new ArrayList<>();
  Rule copy(){
   var r=new Rule(); r.enabled=enabled;r.height=height;r.threshold=threshold;
   r.occurrence=occurrence;r.items.addAll(items);return r;
  }
  double total(){return items.stream().mapToDouble(Item::w).sum();}
  void defaults(Spec spec){
   items.clear();
   for(String value:spec.allowed)items.add(new Item(value,null));
   occurrence=Occurrence.FIRST; threshold=.5;
  }
  Map<String,Integer> mapping(){
   var positions=new HashMap<String,List<Integer>>();
   for(int i=0;i<items.size();i++)positions.computeIfAbsent(items.get(i).value(),v->new ArrayList<>()).add(i);
   var result=new HashMap<String,Integer>();
   positions.forEach((v,p)->result.put(v,switch(occurrence){
    case FIRST->p.getFirst();case MIDDLE->p.get((p.size()-1)/2);case LAST->p.getLast();
   }));
   return result;
  }
  void validate(Spec spec){
   require(occurrence!=null&&items!=null&&!items.isEmpty()&&items.size()<=65536,"状态列表为空或过长");
   require(Math.abs(height)<=1e6 && threshold>=0&&threshold<=1,"高度或阈值越界");
   for(Item i:items)require(i!=null&&spec.allowed.contains(i.value)&&i.w()>=0&&i.w()<=1e12,"非法值或权重："+spec.name);
   if(spec.bool())require(items.size()==2&&!items.getFirst().value.equals(items.getLast().value)
     &&items.stream().allMatch(i->i.weight==null)&&occurrence==Occurrence.FIRST,"布尔列表只能正序或反序");
  }
 }
 static final class Spec {
  final String key,name;
  final Kind kind;
  final Map<class_2248,class_2769> properties=new IdentityHashMap<>();
  final List<class_2248> sources=new ArrayList<>();
  final SortedMap<String,List<String>> owners=new TreeMap<>();
  final SortedSet<String> allowed;
  Spec(String key,String name,Kind kind){
   this.key=key;this.name=name;this.kind=kind;
   allowed=values(kind);
  }
  // Set once from the registered property domains, never from the editable
  // candidate list. A merged group must use the same layer scale on every block.
  int layersPerBlock;
  void inferLayers(){
   int n=allowed.size();
   if(kind!=Kind.INTEGER||!"layers".equals(name)||n<2||!"1".equals(allowed.first())
      ||!Integer.toString(n).equals(allowed.last()))return;
   for(var domain:owners.values())if(domain.size()!=n)return;
   layersPerBlock=n;
  }
  boolean bool(){return kind==Kind.BOOLEAN;}
  String type(){return switch(kind){case BOOLEAN->"布尔";case ENUM->"枚举";case INTEGER->"整数";case OTHER->"自定义";};}
 }
 static SortedSet<String> values(Kind k){
  if(k==Kind.INTEGER)return new TreeSet<>(Comparator.comparingInt(Integer::parseInt));
  return new TreeSet<>();
 }
 static void require(boolean test,String message){if(!test)throw new IllegalArgumentException(message);}
 static final class Catalog {
  final LinkedHashMap<String,class_2248> blocks=new LinkedHashMap<>();
  final SortedMap<String,Spec> specs=new TreeMap<>();
  final Map<String,Map<String,List<String>>> schema=new TreeMap<>();
  Catalog(List<String> ids,boolean shared){
   require(ids!=null&&ids.size()<=4096,"目标过多");
   for(String id:ids){
    var b=Presets.block(id);
    require(b!=null&&Presets.key(b).equals(id)&&!b.method_9564().method_26215(),"目标缺失或为空气 "+id);
    require(blocks.put(id,b)==null,"目标已存在 "+id);
    for(var property:b.method_9564().method_11656().keySet())add(id,b,property,shared);
   }
   specs.forEach((key,s)->{s.inferLayers();schema.put(key,s.owners);});
  }
  private void add(String id,class_2248 b,class_2769 p,boolean shared){
   String name=p.method_11899();
   Class<?> c=p.method_11902();
   Kind k=c==Integer.class?Kind.INTEGER:c==Boolean.class?Kind.BOOLEAN:c.isEnum()?Kind.ENUM:Kind.OTHER;
   if((k==Kind.INTEGER||k==Kind.BOOLEAN)&&p.method_11898().stream().anyMatch(v->!v.toString().equals(p.method_11901(v))))k=Kind.OTHER;
   final Kind kind=k;
   SortedSet<String> domain=values(k);
   for(Comparable v:p.method_11898()){
    String raw=p.method_11901(v);
    require(v.equals(p.method_11900(raw).orElse(null))&&domain.add(raw),"属性无法无损还原 "+id+" / "+name);
   }
   require(!domain.isEmpty()&&(k!=Kind.BOOLEAN||domain.size()==2),"属性值域不完整 "+name);
   String prefix=name+"|"+k+"|"+c.getName();
   if(k==Kind.OTHER)prefix+="|"+p.getClass().getName();
   if(!shared)prefix+="|"+String.join(",",domain);
   // Even the same enum class can have a different property codec. A shared token
   // must decode to the same value, and a shared value must have the same token.
   int split=0;
   String key=prefix;
   while(specs.containsKey(key)&&!compatible(specs.get(key),p))key=prefix+"#"+(++split);
   Spec spec=specs.computeIfAbsent(key,s->new Spec(s,name,kind));
   spec.sources.add(b);spec.properties.put(b,p);spec.owners.put(id,List.copyOf(domain));spec.allowed.addAll(domain);
  }
  static boolean compatible(Spec s,class_2769 p){
   if(s.kind==Kind.INTEGER||s.bool())return true;
   for(var other:s.properties.values())for(Comparable v:p.method_11898()){
    String raw=p.method_11901(v);
    var left=other.method_11900(raw);
    if(left.isPresent()&&!left.get().equals(v))return false;
    if(other.method_11898().contains(v)&&!other.method_11901(v).equals(raw))return false;
   }
   return true;
  }
 }
 List<String> targets=new ArrayList<>();
 boolean cross,edge=true,center=true,freeze=true,showStats=true,convertHeight=true;
 transient boolean proportional,edgeXZ;
 int radius=2;
 Algorithm algorithm=Algorithm.Triangle;
 // Y with zero extra weight is neutral for keys with a zero per-block shift.
 Offset offset=Offset.Y;
 Domain domain=Domain.CUBE;
 double sigma=1,sigmaSpace=1,sigmaIndex=1,k=0,mix=1,jitter;
 long seed;
 SmoothSettings(){this(java.util.concurrent.ThreadLocalRandom.current().nextLong());}
 private SmoothSettings(long seed){this.seed=seed;}
 Map<String,Rule> rules=new TreeMap<>();
 transient Catalog catalog=new Catalog(List.of(),false);
 // The NSS1 body is frozen. NSS2 carries the immutable, tool-local P1 fragments.
 transient ParallelApi.Options options=new ParallelApi.Options(Map.of());

 // Preserve the NSS1 layout and the saved coefficient of the selected mode.
 private transient double yWeight=0,distanceWeight=1;
 void selectOffset(Offset next){
  if(next==offset)return;
  if(offset==Offset.Y)yWeight=k;
  if(offset==Offset.XYZ)distanceWeight=k;
  offset=next;
  if(next==Offset.Y)k=yWeight;
  if(next==Offset.XYZ)k=distanceWeight;
 }
 boolean hasLayerScale(){return catalog.specs.values().stream().anyMatch(spec->spec.layersPerBlock>0);}
 void useLayerScale(){
  if(!hasLayerScale())return;
  selectOffset(Offset.Y);convertHeight=true;k=0;
  catalog.specs.forEach((key,spec)->{if(spec.layersPerBlock>0)rules.get(key).height=spec.layersPerBlock;});
 }
 double shift(Rule rule){return offset!=Offset.OFF&&convertHeight?rule.height:0;}
 void indexed(List<String> ids,boolean shared){
  var before=rules;
  configure(ids,shared);
  catalog.specs.forEach((id,spec)->{
   Rule r=rules.get(id),old=before.get(id);
   if(!spec.bool()&&(old==null&&r.height==spec.layersPerBlock||old!=null&&old.height==old.items.size()))r.height=r.items.size();
  });
 }
 void configure(List<String> ids,boolean shared){
  var next=new Catalog(ids,shared);
  var nr=new TreeMap<String,Rule>();
  for(var s:next.specs.values()){
   var prior=catalog.specs.get(s.key);
   if(prior==null){
    var matches=catalog.specs.values().stream().filter(o->o.name.equals(s.name)&&o.kind==s.kind&&
     !Collections.disjoint(o.owners.keySet(),s.owners.keySet())).toList();
    if(matches.size()==1)prior=matches.getFirst();
   }
   Rule rule=new Rule();rule.defaults(s);rule.height=s.layersPerBlock;
   if(prior!=null){
    var old=rules.get(prior.key).copy();
    // A change of group may add or remove an ambiguous source. Carry manual
    // settings through unchanged, but don't leak an inferred step to a mixed scale.
    if(prior.layersPerBlock!=s.layersPerBlock&&old.height==prior.layersPerBlock)
     old.height=s.layersPerBlock;
    // Preserve explicit omissions, weights and duplicates for surviving values.
    var order=old.items.stream().map(Item::value).toList();
    if(order.equals(List.copyOf(prior.allowed))&&old.items.stream().allMatch(i->i.weight==null)){
     old.items.clear();for(String value:s.allowed)old.items.add(new Item(value,null));
    }
    else{
     old.items.removeIf(i->!s.allowed.contains(i.value()));
     for(String v:s.allowed)if(!prior.allowed.contains(v))old.items.add(new Item(v,null));
    }
    if(!old.items.isEmpty())rule=old;
   }
   rule.validate(s);nr.put(s.key,rule);
  }
  targets=new ArrayList<>(ids);cross=shared;catalog=next;rules=nr;
  if(!cross)proportional=false;
 }
 void validate(){
  require(algorithm!=null&&offset!=null&&domain!=null&&radius>=1&&radius<=8,"算法或邻域参数错误");
  for(double v:new double[]{sigma,sigmaSpace,sigmaIndex})require(v>=.001&&v<=1e6,"标准差越界");
  require(k>=0&&k<=1e6&&mix>=0&&mix<=1&&jitter>=0&&jitter<=65536,"强度、抖动或坐标权重越界");
  require(rules!=null&&catalog.specs.keySet().equals(rules.keySet()),"状态键或分组已变化");
  rules.forEach((key,r)->r.validate(catalog.specs.get(key)));
 }
 SmoothSettings snapshot(){
  validate();
  var n=new SmoothSettings(seed);
  n.targets=List.copyOf(targets);n.catalog=catalog;n.options=options;
  n.cross=cross;n.edge=edge;n.center=center;n.freeze=freeze;n.showStats=showStats;n.convertHeight=convertHeight;
  n.radius=radius;n.algorithm=algorithm;n.offset=offset;n.domain=domain;n.proportional=proportional;n.edgeXZ=edgeXZ;
  n.sigma=sigma;n.sigmaSpace=sigmaSpace;n.sigmaIndex=sigmaIndex;n.k=k;n.mix=mix;n.jitter=jitter;
  n.yWeight=yWeight;n.distanceWeight=distanceWeight;
  rules.forEach((key,r)->n.rules.put(key,r.copy()));
  return n;
 }
}
