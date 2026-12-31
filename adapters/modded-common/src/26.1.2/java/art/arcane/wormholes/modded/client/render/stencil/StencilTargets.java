package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.wormholes.modded.client.render.WormholesRenderers;
import com.mojang.blaze3d.opengl.GlStateManager;
import com.mojang.blaze3d.opengl.GlTexture;
import com.mojang.blaze3d.pipeline.MainTarget;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.TextureFormat;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL30C;

/**
 * Gives the main target and the saved images of the views stencil bits. This version has no texture format with a stencil, so
 * the OpenGL formats are replaced while such a texture is created.
 */
public final class StencilTargets {
    static final String LAYER_LABEL = "Wormholes portal layer ";
    private static final IntSet STENCILED = new IntOpenHashSet();
    private static boolean requested;

    private StencilTargets() {
    }

    /** Whether a target takes part in the views. The outline target and the targets of other mods keep the depth they ask for. */
    public static boolean stencilTarget(RenderTarget target, String label) {
        return target instanceof MainTarget || label != null && label.startsWith(LAYER_LABEL);
    }

    /** Runs {@code creation}; with {@code stencil} the depth texture it makes gets stencil bits when the device has them. */
    public static void createTarget(boolean stencil, Runnable creation) {
        boolean previous = requested;
        requested = stencil && WormholesRenderers.device().stencilAttachment();
        try {
            creation.run();
        } finally {
            requested = previous;
        }
    }

    public static int internalFormat(TextureFormat format, int original) {
        return replaced(format) ? GL30C.GL_DEPTH32F_STENCIL8 : original;
    }

    public static int externalFormat(TextureFormat format, int original) {
        return replaced(format) ? GL30C.GL_DEPTH_STENCIL : original;
    }

    public static int pixelType(TextureFormat format, int original) {
        return replaced(format) ? GL30C.GL_FLOAT_32_UNSIGNED_INT_24_8_REV : original;
    }

    public static void created(GpuTexture texture) {
        if (texture instanceof GlTexture created && replaced(created.getFormat())) {
            STENCILED.add(created.glId());
        }
    }

    /** OpenGL gives the id of a deleted texture to a later one. */
    public static void destroyed(int texture) {
        STENCILED.remove(texture);
    }

    public static boolean available(RenderTarget target) {
        return target.getDepthTexture() instanceof GlTexture depth && STENCILED.contains(depth.glId());
    }

    /** Minecraft attaches the depth aspect only. */
    public static void attach(int framebuffer, int depth) {
        if (!STENCILED.contains(depth)) {
            return;
        }
        int bound = GlStateManager.getFrameBuffer(GL30C.GL_DRAW_FRAMEBUFFER);
        GlStateManager._glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, framebuffer);
        GlStateManager._glFramebufferTexture2D(GL30C.GL_DRAW_FRAMEBUFFER, GL30C.GL_STENCIL_ATTACHMENT, GL11C.GL_TEXTURE_2D, depth, 0);
        GlStateManager._glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, bound);
    }

    private static boolean replaced(TextureFormat format) {
        return requested && format.hasDepthAspect();
    }
}
