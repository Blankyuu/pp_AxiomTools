package niuma.axiom;
import com.moulberry.axiom.clipboard.ClipboardObject;
import com.moulberry.axiom.tools.stamp.*;
import com.moulberry.axiom.utils.IntMatrix;
import net.minecraft.class_2350.class_2351;
import java.util.*;
final class Turn {
 static final Map<TransformedBlockRegions,TransformedBlockRegions> origins=new WeakHashMap<>();
 static TransformedBlockRegions template(StampPlacement p){return origins.getOrDefault(p.originalSet(),p.originalSet());}
 static final Map<Object,TransformedBlockRegions> batch=new IdentityHashMap<>();
 static StampPlacement apply(StampPlacement a,int turns,int axis){
  if(axis==1)return a.rotateY(turns);
  var set=batch.get(a.blockRegion());
  if(set==null){
   var src=new ClipboardObject.Anonymous(a.blockRegion(),a.blockEntities(),List.of(),"",0,true);
   var result=ClipboardObject.rotate(src,axis==0?class_2351.field_11048:class_2351.field_11051,turns);
   set=new TransformedBlockRegions(result.blockRegion(),result.blockEntities());
   origins.put(set,template(a));batch.put(a.blockRegion(),set);
  }
  var y=class_2351.field_11052;
  return new StampPlacement(set.getBlocks(y,0,false,false),set.getBlockEntities(y,0,false,false),set,0,false,false,a.x(),a.y(),a.z(),a.baseX(),a.baseY(),a.baseZ());
 }
 static Multi.Pos position(Multi.Pos a,int dx,int dy,int dz,int turns,int axis,Multi.Pos c){
  int x=a.x()-c.x(),y=a.y()-c.y(),z=a.z()-c.z();
  IntMatrix m=new IntMatrix();
  if(axis==0)m.rotateX(turns);else if(axis==1)m.rotateY(turns);else m.rotateZ(turns);
  return new Multi.Pos(c.x()+m.transformX(x,y,z)+dx,c.y()+m.transformY(x,y,z)+dy,c.z()+m.transformZ(x,y,z)+dz,(a.rotations()+turns)%4);
 }
}
