package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.WormholesClient;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
public abstract class PortalUseMixin {
    @Inject(method = "startUseItem", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/InteractionHand;values()[Lnet/minecraft/world/InteractionHand;"), cancellable = true)
    private void wormholes$useThroughPortal(CallbackInfo callback) {
        WormholesClient client = WormholesClient.instance();
        if (client != null && client.seamlessTravel().useThroughPortal(client.session())) {
            callback.cancel();
        }
    }
}
