package prism.probes;

import prism.PortalWalk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "art.arcane.wormholes.modded.client.render.stencil.InlineViewPass", remap = false)
abstract class NativeProbe {
    // A claimed surface can be outside the frustum. Only count completed stencil passes.
    @Inject(method = "drawView", at = @At("TAIL"))
    private void drawn(CallbackInfo ci) {
        PortalWalk.draws++;
    }
}
