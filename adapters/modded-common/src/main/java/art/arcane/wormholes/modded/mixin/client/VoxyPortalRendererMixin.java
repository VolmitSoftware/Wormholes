package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.stencil.PortalStencilRenderer;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Voxy's Sodium, visibility and fog hooks share a viewport and write to the main target.
 * A portal layer needs its own clipping, fog and depth. Use Voxy's no-renderer path
 * until the outer view resumes, without replacing the holder or its world engine.
 */
@Pseudo
@Mixin(targets = "me.cortex.voxy.client.core.IVoxyRenderSystemHolder", remap = false)
public interface VoxyPortalRendererMixin {
    @ModifyReturnValue(method = "getNullableHolder()Lme/cortex/voxy/client/core/IVoxyRenderSystemHolder;",
        at = @At("RETURN"), require = 0)
    private static VoxyPortalRendererMixin wormholes$outerRenderer(VoxyPortalRendererMixin holder) {
        return holder != null && PortalStencilRenderer.instance().nested() ? null : holder;
    }
}
