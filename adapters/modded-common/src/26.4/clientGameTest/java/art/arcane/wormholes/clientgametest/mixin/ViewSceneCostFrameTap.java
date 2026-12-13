package art.arcane.wormholes.clientgametest.mixin;

import art.arcane.wormholes.clientgametest.ViewSceneCostTap;
import art.arcane.wormholes.modded.client.render.ClientPortalRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ClientPortalRenderer.class, remap = false)
public abstract class ViewSceneCostFrameTap {
    @Inject(method = "placeInPackScene", at = @At("HEAD"))
    private void wormholesTest$sceneStarted(CallbackInfo callback) {
        ViewSceneCostTap.sceneStarted();
    }

    @Inject(method = "placeInPackScene", at = @At("RETURN"))
    private void wormholesTest$sceneEnded(CallbackInfo callback) {
        ViewSceneCostTap.sceneEnded();
    }

    @Inject(method = "compositeAfterShaders", at = @At("HEAD"))
    private void wormholesTest$compositeStarted(CallbackInfo callback) {
        ViewSceneCostTap.compositeStarted();
    }

    @Inject(method = "compositeAfterShaders", at = @At("RETURN"))
    private void wormholesTest$compositeEnded(CallbackInfo callback) {
        ViewSceneCostTap.compositeEnded();
    }
}
