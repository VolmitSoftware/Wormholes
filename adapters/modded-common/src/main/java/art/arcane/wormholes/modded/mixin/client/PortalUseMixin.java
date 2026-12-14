package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.WormholesClient;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Minecraft.class)
public abstract class PortalUseMixin {
    @Inject(method = "pick", at = @At("RETURN"))
    private void wormholes$pick(float partialTick, CallbackInfo callback) {
        WormholesClient client = WormholesClient.instance();
        if (client != null) {
            client.seamlessTravel().interaction().pick(client.session());
        }
    }

    @Inject(method = "pickBlockOrEntity", at = @At("HEAD"), cancellable = true)
    private void wormholes$pickItem(CallbackInfo callback) {
        WormholesClient client = WormholesClient.instance();
        if (client != null && client.seamlessTravel().interaction().pickItem(client.session())) {
            callback.cancel();
        }
    }

    @Inject(method = "startAttack", at = @At("HEAD"), cancellable = true)
    private void wormholes$startAttack(CallbackInfoReturnable<Boolean> callback) {
        WormholesClient client = WormholesClient.instance();
        if (client != null && client.seamlessTravel().interaction().attack(true, true)) {
            callback.setReturnValue(false);
        }
    }

    @Inject(method = "continueAttack", at = @At("HEAD"), cancellable = true)
    private void wormholes$continueAttack(boolean down, CallbackInfo callback) {
        WormholesClient client = WormholesClient.instance();
        if (client != null && client.seamlessTravel().interaction().attack(false, down)) {
            callback.cancel();
        }
    }

    @Inject(method = "startUseItem", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/InteractionHand;values()[Lnet/minecraft/world/InteractionHand;"), cancellable = true)
    private void wormholes$useThroughPortal(CallbackInfo callback) {
        WormholesClient client = WormholesClient.instance();
        if (client != null && client.seamlessTravel().useThroughPortal(client.session())) {
            callback.cancel();
        }
    }
}
