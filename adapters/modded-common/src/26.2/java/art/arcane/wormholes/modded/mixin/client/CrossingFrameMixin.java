package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.WormholesClient;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
public abstract class CrossingFrameMixin {
    @Shadow @Final private Camera mainCamera;

    @Inject(method = "update", at = @At("RETURN"))
    private void wormholes$moveCamera(DeltaTracker tracker, CallbackInfo callback) {
        WormholesClient client = WormholesClient.instance();
        if (client != null) {
            client.seamlessTravel().frame(mainCamera, tracker);
        }
    }

    @WrapMethod(method = "extract")
    private void wormholes$extractCrossing(DeltaTracker tracker, boolean advanceGameTime, Operation<Void> original) {
        WormholesClient client = WormholesClient.instance();
        if (client == null) {
            original.call(tracker, advanceGameTime);
        } else {
            client.seamlessTravel().view().within(() -> original.call(tracker, advanceGameTime));
        }
    }

    @WrapMethod(method = "render")
    private void wormholes$renderCrossing(DeltaTracker tracker, boolean advanceGameTime, Operation<Void> original) {
        WormholesClient client = WormholesClient.instance();
        if (client == null) {
            original.call(tracker, advanceGameTime);
            return;
        }
        try {
            client.seamlessTravel().view().within(() -> original.call(tracker, advanceGameTime));
        } finally {
            client.seamlessTravel().view().finish(mainCamera);
        }
    }
}
