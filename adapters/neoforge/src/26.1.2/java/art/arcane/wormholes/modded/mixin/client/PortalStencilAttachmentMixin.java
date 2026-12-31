package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.stencil.StencilTargets;
import com.mojang.blaze3d.opengl.DirectStateAccess;
import com.mojang.blaze3d.opengl.GlTexture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(GlTexture.class)
public abstract class PortalStencilAttachmentMixin {
    @Inject(method = "createFbo(Lcom/mojang/blaze3d/opengl/DirectStateAccess;IZ)I", at = @At("RETURN"))
    private void wormholes$attachStencil(DirectStateAccess access, int depth, boolean stencil, CallbackInfoReturnable<Integer> callback) {
        StencilTargets.attach(callback.getReturnValueI(), depth);
    }
}
