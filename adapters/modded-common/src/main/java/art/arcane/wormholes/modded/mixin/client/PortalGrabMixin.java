package art.arcane.wormholes.modded.mixin.client;

import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import art.arcane.wormholes.modded.client.PortalGrabInput;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
public abstract class PortalGrabMixin {
    @Inject(method = "tick", at = @At("HEAD"))
    private void wormholes$grabTick(CallbackInfo callback) {
        PortalGrabInput.tick();
    }

    @Inject(method = "startUseItem", at = @At("HEAD"), cancellable = true)
    private void wormholes$grabUse(CallbackInfo callback) {
        if (PortalGrabInput.use()) {
            callback.cancel();
        }
    }

    @Inject(method = "startAttack", at = @At("HEAD"), cancellable = true)
    private void wormholes$grabCancel(CallbackInfoReturnable<Boolean> callback) {
        if (PortalGrabInput.attack(true)) {
            callback.setReturnValue(false);
        }
    }

    @Inject(method = "continueAttack", at = @At("HEAD"), cancellable = true)
    private void wormholes$grabHeld(boolean down, CallbackInfo callback) {
        if (down && PortalGrabInput.attack(false)) {
            callback.cancel();
        }
    }
}
