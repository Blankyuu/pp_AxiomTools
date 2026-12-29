package niuma.axiom;

import java.util.EnumSet;
import com.moulberry.axiom.*;
import com.moulberry.axiom.capabilities.Capability;
import com.moulberry.axiom.clipboard.Selection;
import com.moulberry.axiom.editor.EditorUI;
import com.moulberry.axiom.editor.widgets.BrushWidget;
import com.moulberry.axiom.pather.async.*;
import com.moulberry.axiom.render.*;
import com.moulberry.axiom.render.regions.ChunkedBlockRegion;
import com.moulberry.axiom.restrictions.AxiomPermission;
import com.moulberry.axiom.tools.Tool;
import com.moulberry.axiom.utils.RegionHelper;
import net.minecraft.*;
import static com.moulberry.axiom.UserAction.ActionResult.*;
import static niuma.axiom.SmoothStroke.*;

/** State Smooth Tool. Native path generation is the only work off the client thread. */
public final class StateSmoothTool implements Tool,SmoothStroke.Output {
 static final String ID="niuma_state_smooth";
 private ChunkedBlockRegion region=new ChunkedBlockRegion(),back=new ChunkedBlockRegion();
 private boolean replacing;
 Tool owner=this;
 ParallelApi.GradientPath gradient;
 String overlayId(){return gradient==null?ID:NatHTool.ID;}
 final SmoothPanel panel=new SmoothPanel();
 final NatCanvas canvas=new NatCanvas(this);
 private ViewportPath path;
 private GuardedPath geometry;
 private boolean acquired;
 private class_638 world,retryIn;
 SmoothStroke active;

 public String name(){return "状态平滑工具";}
 public String keybindId(){return ID;}
 public int defaultKeybind(){return 0;}
 public char iconChar(){return '\ue926';}
 public boolean showToolSmoothing(){return true;}
 public EnumSet<AxiomPermission> requiredPermissions(){
  return EnumSet.of(AxiomPermission.TOOL_SMOOTH,AxiomPermission.BUILD_SECTION);
 }
 boolean allowed(boolean freeze){
  return AxiomClient.hasPermissions(requiredPermissions())&&(!freeze||Capability.NO_UPDATES.allowedByServer())
    &&(gradient==null||AxiomClient.hasPermissions(EnumSet.of(AxiomPermission.NO_UPDATES,AxiomPermission.BUILD_PLACE)));
 }
 public void displayImguiOptions(){canvas.options();}
 public boolean initiateAdjustment(){return active==null&&retryIn==null&&!canvas.selectionMode()&&!canvas.busy()&&panel.brush.initiateAdjustment();}
 public class_241 renderAdjustment(float dx,float dy,class_241 p){return panel.brush.renderAdjustment(dx,dy,p);}
 public String listenForEsc(){return active==null&&retryIn==null&&!canvas.cancellable()?null:"取消状态平滑";}
 public void writeSettings(class_2487 n){
  try{panel.validateSeed();SmoothPresets.write(n,panel.s,panel.brushData());}
  catch(RuntimeException e){panel.warn(e);}
 }
 public void loadSettings(class_2487 n){
  if(active!=null||retryIn!=null||canvas.busy())return;
  try{
   if(SmoothPresets.hasSettings(n))panel.load(SmoothPresets.read(n));
   else if(n.method_10545("BrushShape"))panel.loadBrushOnly(SmoothPresets.Brush.from(n));
   else panel.defaults();
  }catch(RuntimeException e){panel.warn(e);}
 }
 public void toolDeselected(){endStroke();canvas.leave();panel.dismiss();}
 public void afterBlockBufferUndo(){reset();}
 public void afterBlockBufferRedo(){reset();}
 public void reset(){endStroke();canvas.cancel();panel.dismiss();}
 void endStroke(){
  if(active!=null&&!active.submitted&&!active.cancelled)active.cancel("笔划已取消");
  if(path!=null){path.close();path=null;}
  if(active!=null){panel.last=active.stats;panel.status=active.message;}
  active=null;world=null;retryIn=null;geometry=null;canvas.finishBrush();
  region.clear();back.clear();replacing=false;
  if(acquired){acquired=false;ChunkRenderOverrider.release(ID);}
 }
 private void abort(String why){
  if(active!=null)active.cancel(why);
  endStroke();panel.status=why;
 }
 // finish() normally asks for one more mouse ray via update(false). When the
 // cursor has left the viewport only drain the previous, accepted positions.
 static final class ViewportPath extends AsyncToolPathProvider {
  boolean sample=true;
  ViewportPath(AsyncToolPather geometry){super(geometry);}
  @Override public void update(boolean drain){if(sample)super.update(drain);}
 }
 private boolean finishSegment(boolean overWorld){
  if(path==null)return true;
  path.sample=overWorld;
  active.beginBatch();
  long start=System.nanoTime();
  path.finish();path=null;
  // Native finish drops queued positions if its five-second timeout expires.
  if(System.nanoTime()-start>=4_900_000_000L){abort("原生路径超时，整笔取消");return false;}
  return true;
 }
 static final class GuardedPath implements AsyncToolPather {
  final AsyncToolPather delegate;
  volatile boolean failed;
  GuardedPath(AsyncToolPather delegate){this.delegate=delegate;}
  public void update(){delegate.update();}
  public void acceptInitial(long point){
   try{delegate.acceptInitial(point);}catch(RuntimeException|Error ex){failed=true;throw ex;}
  }
  public void accept(long[] points){
   try{delegate.accept(points);}catch(RuntimeException|Error ex){failed=true;throw ex;}
  }
 }
 public UserAction.ActionResult callAction(UserAction a,Object arg){
  if(a==UserAction.ESCAPE&&(active!=null||retryIn!=null||canvas.cancellable())){
   abort("已取消，未写入世界");canvas.cancel();return USED_STOP;
  }
  if(a!=UserAction.RIGHT_MOUSE)return NOT_HANDLED;
  if(canvas.selectionMode()){panel.status="当前为原生选区模式，切换到笔刷后可右键绘制";return USED_STOP;}
  if(active==null&&EditorUI.isMainFrameHovered()){
   retryIn=null;
   if(panel.editing()){panel.status="请先应用或取消未完成的编辑，再右键绘制";return USED_STOP;}
   begin();
  }
  return USED_STOP;
 }
 private void begin(){beginAt(null);}
 void beginAt(class_2338 point){
  try{
   panel.s.freeze=true;
   if(!allowed(false)){panel.status="缺少平滑或区段编辑权限，请核对服务器连接和权限";return;}
   if(panel.s.freeze&&!Capability.NO_UPDATES.allowedByServer()){
    panel.status="服务器未允许冻结更新。请核对服务器 No Updates 权限。";return;
   }
   if(point==null){var hit=Tool.raycastBlock();if(hit!=null)point=hit.getBlockPos();}
   if(point==null){
    retryIn=class_310.method_1551().field_1687;
    panel.status=retryIn==null?"请对准目标方块落笔":"等待命中方块 · 松开右键取消";
    return;
   }
   world=class_310.method_1551().field_1687;
   if(world==null)return;
   panel.validateSeed();
   var shape=panel.brush.getBrushShape();
   var box=shape.boundingBox();var a1=box.pos1();var a2=box.pos2();
   long volume=Math.multiplyExact(1L+Math.abs((long)a1.method_10263()-a2.method_10263()),
    Math.multiplyExact(1L+Math.abs((long)a1.method_10264()-a2.method_10264()),1L+Math.abs((long)a1.method_10260()-a2.method_10260())));
   if(volume>NatLimit.BOX){abort("笔刷包围盒过大，请缩小形状或半径");return;}
   active=new SmoothStroke(panel.s,world.method_27983().method_29177().toString(),new SmoothWorld(world),this,canvas.enabled());
   panel.status="";
   geometry=new GuardedPath(new AsyncToolPatherUnique(shape,active::add));
   if(!canvas.start(active,volume)){ChunkRenderOverrider.acquire(ID);acquired=true;}
   // Prime the exact shape on the press hit before handing it to the worker.
   // The native unique pather deduplicates the first asynchronous sample.
   active.beginBatch();
   geometry.acceptInitial(point.method_10063());
   geometry.update();
   if(active.cancelled){endStroke();return;}
   path=new ViewportPath(geometry);
   active.beginBatch();
   path.update();
  }catch(RuntimeException ex){endStroke();panel.warn(ex);}
 }
 private void outline(AxiomWorldRenderContext context){
  var hit=Tool.raycastBlock();
  Selection.render(context,hit!=null);
  if(hit!=null)panel.brush.renderPreview(context,class_243.method_24954(hit.getBlockPos()),3);
 }
 public void render(AxiomWorldRenderContext context){
  // Native input can arrive before a usable ray. Only a press initiated in the
  // viewport may wait for a hit. Never synthesize a press from a held button.
  if(retryIn!=null){
   var pressedIn=retryIn;retryIn=null;
   if(pressedIn==class_310.method_1551().field_1687&&!Tool.cancelUsing()&&Tool.isMouseDown(1)&&
     EditorUI.isMainFrameHovered()&&!canvas.selectionMode()&&!panel.editing()){
    begin();
    if(retryIn!=null){Selection.render(context,false);return;}
   }else panel.status="未命中目标，本笔未开始";
  }
  try{
   if(canvas.world(context))return;
   if(active==null){outline(context);return;}
   if(Tool.cancelUsing()||class_310.method_1551().field_1687!=world||!allowed(active.s.freeze)){
    abort("世界、编辑器或权限已改变，笔划取消");return;
   }
   if(!active.released){
    boolean inside=EditorUI.isMainFrameHovered();
    if(!Tool.isMouseDown(1)){
     if(!finishSegment(inside&&!active.limited))return;
     active.release();
    }else if(active.limited){
     if(!finishSegment(false))return;
     Selection.render(context,true);
    }else if(inside){
     // Re-entry starts a new segment without drawing a line behind the panel.
     if(path==null)path=new ViewportPath(geometry);
     // SmoothTool keeps the selection and the actual result, not the idle shape.
     Selection.render(context,true);
     active.beginBatch();
     path.update();
    }else if(!finishSegment(false))return;
   }
   if(geometry.failed){abort("原生路径处理失败，未提交");return;}
   if(active.cancelled){endStroke();return;}
   if(canvas.drawing()){
    canvas.draw(active,context);
    if(active.cancelled||active.submitted)endStroke();
    return;
   }
   long until=System.nanoTime()+3_000_000L;
   try{active.calculate(until);}
   catch(NatLimit exhausted){if(!active.fallback(exhausted,active.limit))endStroke();return;}
   if(replacing&&active.cursor==active.limit){
    var previous=region;region=back;back=previous;back.clear();
    ChunkRenderOverrider.clear();
    active.changes.forEach((p,b)->ChunkRenderOverrider.setBlock(p.x(),p.y(),p.z(),b));
    replacing=false;
   }
   boolean alreadyShown=active.shown;
   if(region.count()>0)region.render(context,class_243.field_1353,.8f,.18f);
   active.displayed();
   // A slow preview must never consume the next snapshot verification slice.
   if(alreadyShown&&active.released)active.commit(System.nanoTime()+3_000_000L);
   if(active.cancelled||active.submitted)endStroke();
  }catch(RuntimeException ex){endStroke();panel.warn(ex);}
 }
 public void clear(){
  if(active!=null&&!active.cancelled&&acquired&&region.count()>0){
   replacing=true;back.clear();return;
  }
  region.clear();
  if(acquired)ChunkRenderOverrider.clear();
 }
 public void preview(P p,class_2680 result){
  if(replacing){back.addBlock(p.x(),p.y(),p.z(),result);return;}
  region.addBlock(p.x(),p.y(),p.z(),result);
  ChunkRenderOverrider.setBlock(p.x(),p.y(),p.z(),result);
 }
 public void submit(int size){
  if(size==0||region.count()!=size||!allowed(active.s.freeze)||world!=class_310.method_1551().field_1687)
   throw new IllegalStateException("预览数量、世界或权限变化");
  RegionHelper.pushBlockRegionChange(region,"状态平滑 · "+size);
 }
}
