package prism.probes;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import prism.PortalWalk;

@Mixin(targets = "art.arcane.wormholes.modded.client.render.stencil.PortalStencilRenderer", remap = false)
abstract class StencilBaseline {
    @Inject(method = {"renderPortals", "renderDeferredPortals"}, at = @At("HEAD"), cancellable = true)
    private void baseline(CallbackInfo ci) {
        if (PortalWalk.suppressViews) ci.cancel();
    }
}
