package prism.probes;

import art.arcane.wormholes.modded.client.render.ClientPortalRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import prism.PortalWalk;

@Mixin(value = ClientPortalRenderer.class, remap = false)
abstract class TerrainProbe {
    @Inject(method = "drawDestinationSolid", at = @At("RETURN"))
    private void drawn(CallbackInfo ci) {
        PortalWalk.draws++;
    }
}
