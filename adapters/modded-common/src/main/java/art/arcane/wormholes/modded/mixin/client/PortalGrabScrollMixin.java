package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.PortalGrabInput;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MouseHandler.class)
public abstract class PortalGrabScrollMixin {
    @Inject(method = "onScroll", at = @At("HEAD"), cancellable = true)
    private void wormholes$grabWheel(long window, double horizontal, double vertical, CallbackInfo callback) {
        if (PortalGrabInput.scroll(horizontal, vertical)) {
            callback.cancel();
        }
    }
}
