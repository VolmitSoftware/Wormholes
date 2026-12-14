package prism.probes;

import prism.PortalWalk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "art.arcane.wormholes.modded.client.render.stencil.PortalStencilRenderer", remap = false)
abstract class NativeProbe {
    // One batched draw. Each successfully drawn aperture consumes one view from the budget.
    @Inject(method = "drawHistory", require = 0, at = @At(value = "INVOKE", shift = At.Shift.AFTER,
        target = "Lart/arcane/wormholes/modded/client/render/stencil/StencilLayers;claimView()Z"))
    private void reprojected(CallbackInfo ci) {
        PortalWalk.draws++;
        PortalWalk.reprojected++;
    }

    // A claimed surface can be outside the frustum. Only count completed stencil passes.
    @Inject(method = "renderView", at = @At("TAIL"))
    private void drawn(CallbackInfo ci) {
        PortalWalk.draws++;
    }
}
