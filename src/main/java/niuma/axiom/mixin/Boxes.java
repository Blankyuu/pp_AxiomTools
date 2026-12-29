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
@Mixin(value=com.moulberry.axiom.tools.box_select.BoxSelectTool.class,remap=false)
abstract class Boxes implements PointSource {
 @Shadow private Gizmo firstGizmo,secondGizmo;
 @Shadow protected abstract void updateGizmoState(net.minecraft.class_2338 a,net.minecraft.class_2338 b);
 public void nat$collect(Map<Gizmo,IntermediatePlacement> out){if(firstGizmo!=null&&secondGizmo!=null){out.put(firstGizmo,null);out.put(secondGizmo,null);}}
 public void nat$dirty(){updateGizmoState(firstGizmo.getTargetPosition(),secondGizmo.getTargetPosition());}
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
