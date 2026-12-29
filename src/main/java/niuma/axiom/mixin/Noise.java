package niuma.axiom.mixin;
import com.moulberry.axiom.block_maps.BlockColourMap;
import net.minecraft.class_243;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.*;
@Mixin(value=BlockColourMap.class,remap=false)
abstract class Noise {
 @Inject(method="getLab",at=@At("HEAD"),cancellable=true)
 private static void nat$preview(CallbackInfoReturnable<class_243> ci){
  if(niuma.axiom.NoiseGuard.preview())ci.setReturnValue(null);
 }
}
