package niuma.axiom.mixin;
import niuma.axiom.*;
import com.moulberry.axiom.tools.freehand.FreehandDraw;
import com.moulberry.axiom.mask.*;
import com.moulberry.axiom.render.regions.ChunkedBlockRegion;
import net.minecraft.class_2680;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.*;
@Mixin(value=FreehandDraw.class,remap=false)
abstract class Brush {
 @Shadow @Final private ChunkedBlockRegion chunkedBlockRegion;
 @Shadow private boolean paintingAir;
 @Inject(method="render",at=@At("HEAD"))
 private void nat$preview(com.moulberry.axiom.render.AxiomWorldRenderContext context,CallbackInfo ci){
  // Both callbacks write block results, even when Axiom's palette is air.
  if((Object)this instanceof BrushTool)paintingAir=false;
 }
 @Inject(method={"lambda$callAction$1","lambda$callAction$0"},at=@At("HEAD"),cancellable=true,require=2)
 private void nat$paint(MaskContext ctx,MaskElement mask,class_2680 active,int x,int y,int z,CallbackInfo ci){
  if((Object)this instanceof BrushTool tool){
   ci.cancel();ctx.setPosition(x,y,z);
   var plan=tool.stroke();
   if(plan!=null&&mask.test(ctx))plan.paint(chunkedBlockRegion,x,y,z,ctx);
  }
 }
}
