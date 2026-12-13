package art.arcane.wormholes.clientgametest.mixin;

import art.arcane.wormholes.clientgametest.ViewSceneCostTap;
import art.arcane.wormholes.modded.client.render.iris.PackSceneDepth;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = PackSceneDepth.class, remap = false)
public abstract class ViewSceneDepthTap {
    @Inject(method = "snapshot", at = @At("HEAD"))
    private static void wormholesTest$depthStarted(CallbackInfo callback) {
        ViewSceneCostTap.depthStarted();
    }

    @Inject(method = "write", at = @At("RETURN"))
    private static void wormholesTest$depthEnded(CallbackInfo callback) {
        ViewSceneCostTap.depthEnded();
    }
}
