package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.PortalDepthCopy;
import com.mojang.renderpearl.api.textures.GpuTexture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "com.mojang.renderpearl.backend.opengl.GlCommandEncoder")
public abstract class GlDepthStencilCopyMixin {
    @Unique
    private static final PortalDepthCopy WORMHOLES_DEPTH_STENCIL = new PortalDepthCopy();

    @Inject(method = "copyTextureToTexture", at = @At("HEAD"), cancellable = true)
    private void wormholesDepthStencilCopy(GpuTexture source, GpuTexture destination, int mipLevel, int destX, int destY,
                                           int sourceX, int sourceY, int width, int height, CallbackInfo callback) {
        if (mipLevel == 0 && WORMHOLES_DEPTH_STENCIL.copyDepthStencil(source, destination, destX, destY, sourceX, sourceY, width, height)) {
            callback.cancel();
        }
    }
}
