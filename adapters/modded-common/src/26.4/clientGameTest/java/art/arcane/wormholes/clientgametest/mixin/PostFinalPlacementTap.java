package art.arcane.wormholes.clientgametest.mixin;

import art.arcane.wormholes.modded.client.render.ClientPortalRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Keeps views on the post-final composite under a pack with a scene, so a run can compare both placements of one scene. */
@Mixin(value = ClientPortalRenderer.class, remap = false, priority = 500)
public abstract class PostFinalPlacementTap {
    private static final boolean POST_FINAL = Boolean.getBoolean("wormholes.test.postFinal");

    @Inject(method = "placeInPackScene", at = @At("HEAD"), cancellable = true)
    private void wormholesTest$keepPostFinal(CallbackInfo callback) {
        if (POST_FINAL) {
            callback.cancel();
        }
    }
}
