package prism.probes;

import art.arcane.wormholes.modded.client.render.ClientPortalRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import prism.PortalWalk;

@Mixin(value = ClientPortalRenderer.class, remap = false)
abstract class StreamProbe {
    @Inject(method = "hasActivePortals", at = @At("HEAD"), cancellable = true)
    private void baseline(org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<Boolean> result) {
        if (PortalWalk.suppressViews) result.setReturnValue(false);
    }

    @Inject(method = "renderTreeContent", at = @At(value = "FIELD",
        target = "Lart/arcane/wormholes/modded/client/render/ClientPortalRenderer$Portal;capturedTarget:Lcom/mojang/blaze3d/pipeline/TextureTarget;"), require = 0)
    private void reused(org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<Boolean> ci) {
        PortalWalk.reprojected++;
    }

    @Inject(method = "renderTree", at = @At("RETURN"))
    private void reflection(org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<Boolean> ci) {
        if (PortalWalk.MIRRORS && ci.getReturnValueZ()) PortalWalk.draws++;
    }

    @Inject(method = "captureViewDepth", at = @At("RETURN"))
    private void drawn(CallbackInfo ci) {
        if (!PortalWalk.MIRRORS) PortalWalk.draws++;
    }
}
