package art.arcane.wormholes.clientgametest.mixin;

import art.arcane.wormholes.clientgametest.AdjacentSourcePortalsTap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The merged path prepares its rows without {@code renderTreeContent}, so the adjacent test sees each merged row here instead. */
@Mixin(targets = "art.arcane.wormholes.modded.client.render.ClientPortalRenderer", remap = false)
public abstract class AdjacentSourcePortalsMergedTap {
    @Inject(method = "mergedProjection", at = @At("HEAD"), require = 1, allow = 1)
    private void wormholesTest$adjacentMergedRow(@Coerce Object portal, int row, int parentRow, int depth, @Coerce Object dimensions,
                                                 CallbackInfoReturnable<Object> callback) {
        AdjacentSourcePortalsTap.mesh(((AdjacentSourcePortalsProjectionTap.MeshPortalAccess) portal).wormholesTest$adjacentScene().geometry(), depth);
    }
}
