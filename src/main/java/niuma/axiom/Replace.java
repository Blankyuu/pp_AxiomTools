package niuma.axiom;


import com.moulberry.axiom.mask.MaskContext;
import com.moulberry.axiom.render.regions.ChunkedBlockRegion;
import net.minecraft.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public final class Replace {
 static boolean copy,whole;
 static class_2680 from,to;
 static final Map<class_2680,class_2680> exact=new LinkedHashMap<>();
 static final Map<class_2248,class_2680> general=new LinkedHashMap<>();
 final Map<class_2680,class_2680> fixed=Map.copyOf(exact);
 final Map<class_2248,class_2680> defaults=copy?Map.copyOf(general):Map.of();
 final Map<class_2680,class_2680> cache=new ConcurrentHashMap<>();

 static Replace snapshot(){Presets.init();return new Replace();}
 boolean empty(){return fixed.isEmpty()&&defaults.isEmpty();}
 class_2680 convert(class_2680 src){
   var target=fixed.get(src);
   if(target!=null)return target;
   target=defaults.get(src.method_26204());
   if(target==null)return src;
   for(var dest:target.method_11656().keySet()){
     for(var entry:src.method_11656().entrySet()){
       var prop=entry.getKey();
       if(!prop.method_11899().equals(dest.method_11899()))continue;
       var value=dest.method_11900(prop.method_11901(entry.getValue()));
       if(value.isEmpty())return src;
       target=(class_2680)target.method_11657(dest,value.get());
       break;
     }
   }
   return target;
 }
 public void paint(ChunkedBlockRegion out,int x,int y,int z,MaskContext context){
   var src=context.getBlockState();
   if(src==null||src.method_26215())return;
   var dst=cache.computeIfAbsent(src,this::convert);
   if(!src.equals(dst)&&!dst.method_26215())out.addBlock(x,y,z,dst);
 }
 static <K> boolean revise(Map<K,class_2680> rules,K old,K key){
   if(!rules.containsKey(old)||(!old.equals(key)&&rules.containsKey(key)))return false;
   var next=new LinkedHashMap<K,class_2680>();
   rules.forEach((k,v)->next.put(k.equals(old)?key:k,v));
   rules.clear();rules.putAll(next);return true;
 }
 static <K> void move(Map<K,class_2680> rules,K source,K target){
   var keys=new ArrayList<>(rules.keySet());
   int at=keys.indexOf(target);
   if(at<0||!keys.remove(source))return;
   keys.add(at,source);
   var next=new LinkedHashMap<K,class_2680>();
   for(K k:keys)next.put(k,rules.get(k));
   rules.clear();rules.putAll(next);
 }
 static boolean addRule(){
   if(from==null||to==null||from.method_26215()||to.method_26215())return false;
   if(whole&&!copy)return false;
   if(whole)general.put(from.method_26204(),to);else exact.put(from,to);
   from=to=null;return true;
 }
 public static void panel(){ReplacePanel.render();}
}
