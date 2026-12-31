package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.wormholes.modded.client.render.WormholesRenderers;
import com.mojang.blaze3d.GpuFormat;
import com.mojang.blaze3d.opengl.FrameBufferAttachment;
import com.mojang.blaze3d.opengl.GlStateManager;
import com.mojang.blaze3d.opengl.GlTexture;
import com.mojang.blaze3d.opengl.GlTextureView;
import com.mojang.blaze3d.pipeline.MainTarget;
import com.mojang.blaze3d.pipeline.RenderTarget;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL30C;

/** Gives the main target and the saved images of the views stencil bits. */
public final class StencilTargets {
    static final String LAYER_LABEL = "Wormholes portal layer ";

    private StencilTargets() {
    }

    /** Whether a target takes part in the views. The outline target and the targets of other mods keep the depth they ask for. */
    public static boolean stencilTarget(RenderTarget target, String label) {
        return target instanceof MainTarget || label != null && label.startsWith(LAYER_LABEL);
    }

    public static GpuFormat depthFormat(GpuFormat requested) {
        return requested == GpuFormat.D32_FLOAT && WormholesRenderers.device().stencilAttachment() ? GpuFormat.D32_FLOAT_S8_UINT : requested;
    }

    public static boolean available(RenderTarget target) {
        return target.getDepthTexture() != null && target.getDepthTexture().getFormat().hasStencilAspect();
    }

    /** Minecraft attaches the depth aspect only. */
    public static void attach(int framebuffer, FrameBufferAttachment depth) {
        if (!hasStencil(depth)) {
            return;
        }
        int bound = GlStateManager.getFrameBuffer(GL30C.GL_DRAW_FRAMEBUFFER);
        GlStateManager._glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, framebuffer);
        GlStateManager._glFramebufferTexture2D(GL30C.GL_DRAW_FRAMEBUFFER, GL30C.GL_STENCIL_ATTACHMENT, GL11C.GL_TEXTURE_2D, depth.glId(),
            depth.fboMipLevel());
        GlStateManager._glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, bound);
    }

    private static boolean hasStencil(FrameBufferAttachment depth) {
        return switch (depth) {
            case GlTexture texture -> texture.getFormat().hasStencilAspect();
            case GlTextureView view -> view.texture().getFormat().hasStencilAspect();
            case null, default -> false;
        };
    }
}
