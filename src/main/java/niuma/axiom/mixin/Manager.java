package niuma.axiom.mixin;
import niuma.axiom.*;
import com.moulberry.axiom.tools.ToolManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.*;
@Mixin(value=ToolManager.class,remap=false)
abstract class Manager {
 @Inject(method="initializeTools",at=@At("RETURN"))
 private static void nat$add(CallbackInfo ci){
  ToolManager.addTool(new BrushTool());ToolManager.addTool(new SelectButton());
  ToolManager.addTool(new StateSmoothTool());
  ToolManager.addTool(NatHost.gradient());
 }
 @Inject(method="setCurrentToolIndex",at=@At("HEAD"),cancellable=true)
 private static void nat$select(int idx,CallbackInfo ci){
  if(idx>=0&&idx<ToolManager.getTools().size()&&ToolManager.getToolByIndex(idx) instanceof SelectButton && ToolManager.getCurrentTool() instanceof PointSource host){
   Multi.toggle(host);ci.cancel();
  }
 }
}
