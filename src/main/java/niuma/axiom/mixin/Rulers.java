package niuma.axiom.mixin;
import java.util.*;
import niuma.axiom.*;
import com.moulberry.axiom.gizmo.Gizmo;
import com.moulberry.axiom.tools.modelling.GizmoList;
import com.moulberry.axiom.tools.stamp.IntermediatePlacement;
import com.moulberry.axiom.UserAction;
import com.moulberry.axiom.render.AxiomWorldRenderContext;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.*;
@Mixin(value=com.moulberry.axiom.tools.ruler.RulerTool.class,remap=false)
abstract class Rulers implements PointSource {
 @Shadow @Final private static List<GizmoList> lines;
 @Shadow private static boolean renderPointsDirty;
 public void nat$collect(Map<Gizmo,IntermediatePlacement> out){for(var line:lines)for(var g:line.getGizmos())out.put(g,null);}
 public void nat$dirty(){renderPointsDirty=true;}
 @Inject(method="displayImguiOptions",at=@At("HEAD"))
 private void nat$ui(CallbackInfo ci){ Multi.panel(this); }
 @Inject(method="render",at=@At("HEAD"))
 private void nat$before(AxiomWorldRenderContext c,CallbackInfo ci){Multi.start(this,c);}
 @Inject(method="render",at=@At("RETURN"))
 private void nat$after(AxiomWorldRenderContext c,CallbackInfo ci){Multi.finish(this);}
 @Inject(method="reset",at=@At("HEAD"))
 private void nat$reset(CallbackInfo ci){Multi.clear(this);}
 @Inject(method="callAction",at=@At("HEAD"),cancellable=true)
 private void nat$click(UserAction a,Object arg,CallbackInfoReturnable<UserAction.ActionResult> ci){
  if(Multi.block(this,a))ci.setReturnValue(UserAction.ActionResult.USED_STOP);
 }
}
