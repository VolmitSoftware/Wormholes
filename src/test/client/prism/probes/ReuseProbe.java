package prism.probes;

import prism.PortalWalk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "art.arcane.wormholes.modded.client.render.stencil.ViewReuse", remap = false)
abstract class ReuseProbe {
    // One batched draw. Each successfully drawn aperture consumes one view from the budget.
    @Inject(method = "draw", require = 0, at = @At(value = "INVOKE", shift = At.Shift.AFTER,
        target = "Lart/arcane/wormholes/modded/client/render/stencil/ViewNesting;claimView()Z"))
    private void reprojected(CallbackInfo ci) {
        PortalWalk.draws++;
        PortalWalk.reprojected++;
    }
}
