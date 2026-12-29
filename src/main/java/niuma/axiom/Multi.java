package niuma.axiom;
import static imgui.moulberry92.ImGui.*;
import com.moulberry.axiom.editor.EditorUI;
import com.moulberry.axiom.render.AxiomWorldRenderContext;
import com.moulberry.axiom.gizmo.Gizmo;
import com.moulberry.axiom.tools.stamp.*;
import com.moulberry.axiom.UserAction;
import java.util.*;
import java.awt.geom.Path2D;
import org.joml.Vector4f;
import org.joml.Quaternionf;
import net.minecraft.class_2338;

public final class Multi {
 static final LinkedHashSet<Gizmo> selected=new LinkedHashSet<>();
 static final Map<Gizmo,IntermediatePlacement> points=new LinkedHashMap<>();
 static final List<float[]> path=new ArrayList<>();
 static final Map<Gizmo,Pos> before=new LinkedHashMap<>();
 static AxiomWorldRenderContext camera;
 static int mode,op,step=1,pivot=1,axis=1;
 static boolean on;
 static PointSource owner;
 record Pos(int x,int y,int z,int rotations){}
 static Pos pos(Gizmo g){
  var p=points.get(g);
  if(p!=null){var a=p.placement;return new Pos(a.baseX(),a.baseY(),a.baseZ(),a.originalRotations());}
  var v=g.getTargetPosition();return new Pos(v.method_10263(),v.method_10264(),v.method_10260(),0);
 }
 static void reset(){selected.clear();points.clear();before.clear();path.clear();mode=op=0;camera=null;on=false;owner=null;axis=1;pivot=1;}
 public static void clear(PointSource h){if(h==owner)reset();}
 static void connect(PointSource h){if(owner!=h){reset();owner=h;}}
 static void collect(){
  points.clear();owner.nat$collect(points);selected.retainAll(points.keySet());
  if(points.isEmpty()){mode=0;path.clear();}
 }
 public static void toggle(PointSource h){connect(h);on=!on;selected.clear();path.clear();before.clear();mode=on?1:0;op=0;}
 public static boolean block(PointSource h,UserAction a){
  if(h!=owner||!on)return false;
  if(a==UserAction.ESCAPE&&(mode!=0||!selected.isEmpty())){mode=0;selected.clear();path.clear();return true;}
  return mode!=0&&(a==UserAction.LEFT_MOUSE||a==UserAction.RIGHT_MOUSE);
 }
 public static void start(PointSource h,AxiomWorldRenderContext c){
  connect(h);camera=c;before.clear();
  if(on&&mode==0&&selected.size()>1){collect();for(var g:selected)before.put(g,pos(g));}
 }
 public static void finish(PointSource h){
  if(owner!=h||before.isEmpty())return;
  collect();
  for(var g:selected){
   var a=before.get(g);var b=pos(g);
   if(a==null||a.equals(b))continue;
   int turns=Math.floorMod(b.rotations-a.rotations,4);
   for(var q:selected)if(q!=g&&before.containsKey(q)&&pos(q).equals(before.get(q)))
    change(q,b.x-a.x,b.y-a.y,b.z-a.z,turns,1,pivot==0?pos(q):a);
   h.nat$dirty();break;
  }
  before.clear();
 }
 static Pos transform(Pos a,int dx,int dy,int dz,int turns,int axis,Pos c){
  return Turn.position(a,dx,dy,dz,turns,axis,c);
 }
 static void change(Gizmo g,int dx,int dy,int dz,int r,int axis,Pos c){
  var p=points.get(g);var v=transform(pos(g),dx,dy,dz,r,axis,c);
  if(p!=null){
   var a=p.placement;
   if(r!=0)a=Turn.apply(a,r,axis);
   p.placement=a.withBasePosition(v.x,v.y,v.z);
  }
  g.moveToInstantly(new class_2338(v.x,v.y,v.z));
 }
 static boolean volume(Pos a,Pos b,Pos v,boolean sphere){
  double x=v.x-a.x,y=v.y-a.y,z=v.z-a.z,i=b.x-a.x,j=b.y-a.y,k=b.z-a.z;
  return sphere?x*x+y*y+z*z<=i*i+j*j+k*k:x*(x-i)<=0&&y*(y-j)<=0&&z*(z-k)<=0;
 }
 // Resolve half-block ties towards the first selected point. The tie direction
 // follows a signed axis permutation, so recomputing after a turn is stable.
 static int mean(long sum,int anchor,int n){
  long offset=sum-(long)anchor*n;
  return Math.toIntExact(anchor+Long.signum(offset)*((Math.abs(offset)+(n-1L)/2)/n));
 }
 static Pos center(){
  var a=pos(selected.getFirst());
  if(pivot!=1)return a;
  long x=0,y=0,z=0;
  for(var g:selected){var p=pos(g);x+=p.x;y+=p.y;z+=p.z;}
  int n=selected.size();return new Pos(mean(x,a.x,n),mean(y,a.y,n),mean(z,a.z,n),0);
 }
 static void adjust(){mode=0;path.clear();}
 static void sameTemplate(){
  var templates=new HashSet<TransformedBlockRegions>();
  for(var g:selected)templates.add(Turn.template(points.get(g).placement));
  for(var e:points.entrySet())if(templates.contains(Turn.template(e.getValue().placement)))selected.add(e.getKey());
  adjust();
 }
 public static void panel(PointSource h){
  connect(h);
  if(checkbox("控制点多选",on))toggle(h);
  if(!on)return;
  collect();var list=points.keySet();
  if(list.isEmpty()){textWrapped("请先创建控制点，图章请使用延迟放置。");return;}
  boolean stamps=points.get(list.iterator().next())!=null;
  text("已选 "+selected.size()+" / "+list.size());
  if(button("全选")){selected.clear();selected.addAll(list);adjust();}
  sameLine();if(button("反选")){for(var g:list)if(!selected.remove(g))selected.add(g);adjust();}
  sameLine();if(button("清空选择")){selected.clear();adjust();}
  String[] names={"调整","框选","椭圆","套索","自由涂选","点选"};
  for(int i=0;i<names.length;i++){if(i%2==1)sameLine();if(radioButton(names[i],mode==i)){mode=i;path.clear();}}
  if(mode!=0){
   String[] ops={"替换","加选","减选"};
   for(int i=0;i<3;i++){if(i>0)sameLine();if(radioButton(ops[i],op==i))op=i;}
  }
  if(camera!=null&&(mode!=0||!selected.isEmpty()))draw(list);
  if(selected.size()==2){
   boolean box=button("两点长方体");sameLine();boolean ball=button("首点球体");
   if(box||ball){
    var a=pos(selected.getFirst());var b=pos(selected.getLast());
    for(var g:list)if(volume(a,b,pos(g),ball))selected.add(g);
    adjust();
   }
  }
  if(!selected.isEmpty()&&button("仅保留蒙版内的点")){
   var world=net.minecraft.class_310.method_1551().field_1687;
   if(world!=null){
    var mask=com.moulberry.axiom.mask.MaskManager.getSelectionMask();
    var ctx=new com.moulberry.axiom.mask.MaskContext(world);
    selected.removeIf(g->{var v=pos(g);ctx.setPosition(v.x,v.y,v.z);return !mask.test(ctx);});
   }
  }
  if(selected.isEmpty()){separator();return;}
  if(stamps&&button("扩选相同蓝图模板"))sameTemplate();
  int dx=0,dy=0,dz=0,r=0;
  if(button("步长 "+step))step=step==1?5:step==5?10:1;
  if(button("X-"))dx=-step;sameLine();if(button("X+"))dx=step;
  sameLine();if(button("Y-"))dy=-step;sameLine();if(button("Y+"))dy=step;
  if(button("Z-"))dz=-step;sameLine();if(button("Z+"))dz=step;
  if(!stamps&&pivot==0)pivot=1;
  {if(button("旋转轴 "+"XYZ".charAt(axis)))axis=(axis+1)%3;}
  if(button(new String[]{"各自旋转","绕平均点（取整）","绕首点"}[pivot]))pivot=pivot==2?(stamps?0:1):pivot+1;
  if(button("-90°"))r=3;sameLine();if(button("+90°"))r=1;
  if(dx!=0||dy!=0||dz!=0||r!=0){
   var c=center();try{for(var g:selected)change(g,dx,dy,dz,r,axis,pivot==0?pos(g):c);}finally{Turn.batch.clear();}
   h.nat$dirty();adjust();
  }
  separator();
 }
 static boolean hit(float x,float y,Path2D poly){
   var a=path.getFirst();var b=path.getLast();
   float u=(x-(a[0]+b[0])/2)/Math.max(3,Math.abs(a[0]-b[0])/2);
   float v=(y-(a[1]+b[1])/2)/Math.max(3,Math.abs(a[1]-b[1])/2);
   if(mode==5)return Math.hypot(x-b[0],y-b[1])<=8;
   if(mode==1)return Math.abs(u)<=1&&Math.abs(v)<=1;
   if(mode==2)return u*u+v*v<=1;
   if(mode==3)return poly.contains(x,y);
   var last=a;
   for(var pt:path){
     if(java.awt.geom.Line2D.ptSegDistSq(last[0],last[1],pt[0],pt[1],x,y)<=225)return true;
     last=pt;
   }
   return false;
 }
 static void draw(Set<Gizmo> list){
   int w=EditorUI.frameWidth,h=EditorUI.frameHeight;
   float l=getMainViewport().getPosX()+EditorUI.frameX,t=getMainViewport().getPosY()+EditorUI.frameY;
   float mx=getMousePosX(),my=getMousePosY();
   if(mode!=0 && isMouseClicked(0)&&EditorUI.isMainFrameHovered()&&mx>=l&&mx<l+w&&my>=t&&my<t+h){
     path.clear();path.add(new float[]{mx,my});
   }
   var d=getForegroundDrawList();int col=0xff44eaff;
   var poly=new Path2D.Float();
   boolean done=!path.isEmpty()&&!isMouseDown(0);
   if(!path.isEmpty()){
     if((mode<=2||mode==5)&&path.size()>1)path.removeLast();
     if(mode==5||mode<=2||Math.hypot(mx-path.getLast()[0],my-path.getLast()[1])>=2)path.add(new float[]{mx,my});
     var a=path.getFirst();
     if(mode==5)d.addCircleFilled(mx,my,8,0x5544eaff);
     else if(mode==1)d.addRect(Math.min(a[0],mx),Math.min(a[1],my),Math.max(a[0],mx),Math.max(a[1],my),col);
     else if(mode==2){
       float x=mx,y=(my+a[1])/2;
       for(int i=1;i<=64;i++){double f=i*Math.PI/32;
         float xx=(float)(mx+a[0]+(mx-a[0])*Math.cos(f))/2,yy=(float)(my+a[1]+(my-a[1])*Math.sin(f))/2;
         d.addLine(x,y,xx,yy,col);x=xx;y=yy;}
     }else{
       poly.moveTo(a[0],a[1]);var prev=a;
       for(var pt:path){poly.lineTo(pt[0],pt[1]);d.addLine(prev[0],prev[1],pt[0],pt[1],mode==4?0x5544eaff:col,mode==4?30:2);prev=pt;}
       if(mode==3)d.addLine(prev[0],prev[1],a[0],a[1],col);
     }
     // A cancelled/degenerate lasso must not wipe the previous selection.
     if(done&&mode==3&&(path.size()<3||new java.awt.geom.Area(poly).isEmpty())){
       path.clear();done=false;
     }
     if(done&&op==0)selected.clear();
   }
   var rot=new Quaternionf(camera.rotation()).conjugate();
   for(var p:list){
     var a=pos(p);
     var v=new Vector4f((float)(a.x+.5-camera.x()),(float)(a.y+.5-camera.y()),(float)(a.z+.5-camera.z()),1);
     v.rotate(rot).mul(camera.projection());
     if(v.w<=0||Math.abs(v.x)>v.w||Math.abs(v.y)>v.w)continue;
     float x=l+w*(1+v.x/v.w)/2,y=t+h*(1-v.y/v.w)/2;
     boolean inside=!path.isEmpty()&&hit(x,y,poly);
     if(done&&inside){if(op==2)selected.remove(p);else selected.add(p);}
     if(inside||selected.contains(p)||mode!=0)d.addCircleFilled(x,y,inside?6:4,inside?col:selected.contains(p)?0xff42ff66:0xbbffffff);
   }
   if(done)path.clear();
 }
}




