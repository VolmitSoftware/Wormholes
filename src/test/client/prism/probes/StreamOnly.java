package prism.probes;

import art.arcane.wormholes.modded.client.render.stencil.PortalStencilRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Exercise streamed terrain on devices where the native stencil path would own the view. */
@Mixin(value = PortalStencilRenderer.class, remap = false)
abstract class StreamOnly {
    @Inject(method = "beginFrame", at = @At("HEAD"), cancellable = true)
    private void useStream(CallbackInfoReturnable<Boolean> result) {
        result.setReturnValue(false);
    }
}
