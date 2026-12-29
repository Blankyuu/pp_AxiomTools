package niuma.axiom;

import net.minecraft.*;
import com.moulberry.axiom.mask.*;
import com.moulberry.axiom.utils.RegionHelper;
import java.lang.reflect.Proxy;
import java.util.Set;
import java.util.function.Function;
import static niuma.axiom.SmoothStroke.P;

/** Native masks include the current selection. Capture the two filters once per press. */
final class SmoothWorld implements SmoothStroke.Access {
 final class_638 level;
 final MaskElement source,destination;
 final MaskContext context;
 final Set<class_2248> custom;
 SmoothWorld(class_638 level){
  this(level,MaskManager.getSourceMask(),MaskManager.getDestMask(),RegionHelper.getCustomNbtBlockSet());
 }
 SmoothWorld(class_638 level,MaskElement source,MaskElement destination,Set<class_2248> custom){
  this.level=level;this.source=source;this.destination=destination;this.custom=custom;
  context=new MaskContext(level);
 }
 public SmoothStroke.Access fresh(){return new SmoothWorld(level);}
 public class_2680 state(P p){
  if(p.y()<level.method_31607()||p.y()>=level.method_31600()||
    level.method_8402(p.x()>>4,p.z()>>4,class_2806.field_12803,false)==null)return null;
  return level.method_8320(p.pos());
 }
 public boolean protectedData(P p,class_2680 state){
  return state.method_31709()||(!state.method_26215()&&custom.contains(state.method_26204()))||level.method_8321(p.pos())!=null;
 }
 public boolean mask(P p){
  context.setPosition(p.x(),p.y(),p.z());
  if(!source.test(context))return false;
  context.setPosition(p.x(),p.y(),p.z());
  return destination==source||destination.test(context);
 }
 /** No-updates OFF is an opt-in stability check, not permission to change neighbors.
  * updateShape receives a read-only view, never the live world. Reject other calls
  * (scheduling, writes, unknown mod APIs) and any change, including to air. */
 public boolean stable(P p,class_2680 candidate,Function<P,class_2680> read){
  var center=p.pos();
  boolean[] unsupported={false};
  class_1936 view=(class_1936)Proxy.newProxyInstance(class_1936.class.getClassLoader(),new Class<?>[]{class_1936.class},
   (proxy,method,args)->{
    if(args!=null&&args.length==1&&args[0] instanceof class_2338 pos&&
     (method.getReturnType()==class_2680.class||method.getReturnType()==class_3610.class)){
     P target=point(pos);
     class_2680 block=target.equals(p)?candidate:read.apply(target);
     if(block!=null)return method.getReturnType()==class_2680.class?block:block.method_26227();
    }
    unsupported[0]=true;throw new UnsupportedOperationException("只读邻接检查");
   });
  for(var direction:class_2350.values()){
   var adjacent=center.method_10093(direction);
   var neighbor=read.apply(point(adjacent));
   if(neighbor==null)return false;
   try{
    var natural=candidate.method_26191(direction,neighbor,view,center,adjacent);
    if(unsupported[0]||!candidate.equals(natural))return false;
   }catch(RuntimeException ex){return false;}
  }
  return true;
 }
 private static P point(class_2338 p){return new P(p.method_10263(),p.method_10264(),p.method_10260());}
}
