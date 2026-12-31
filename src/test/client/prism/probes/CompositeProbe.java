package prism.probes;

import prism.PortalWalk;
import com.mojang.blaze3d.pipeline.RenderTarget;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "art.arcane.wormholes.modded.client.render.stencil.LayerCompositor", remap = false)
abstract class CompositeProbe {
    @Inject(method = "composite", at = @At("RETURN"))
    private void drawn(RenderTarget target, int inner, int outer, CallbackInfo ci) {
        PortalWalk.width = target.width;
        PortalWalk.draws++;
    }
}
