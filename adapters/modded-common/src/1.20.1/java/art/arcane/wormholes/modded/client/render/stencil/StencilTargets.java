package art.arcane.wormholes.modded.client.render.stencil;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL30C;
import org.slf4j.Logger;

/**
 * Gives render targets stencil bits. Every target gets them, not only the main one, because the game copies depth between
 * targets and that needs equal formats. Render thread only.
 */
public final class StencilTargets {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final IntSet TEXTURES = new IntOpenHashSet();
    private static boolean announced;

    private StencilTargets() {
    }

    public static boolean available(RenderTarget target) {
        return TEXTURES.contains(target.getDepthTextureId());
    }

    /** Adds the stencil to a target that has just made its buffers. */
    public static void ensure(RenderTarget target) {
        int texture = target.getDepthTextureId();
        if (!target.useDepth || texture <= 0) {
            return;
        }
        int boundTexture = GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D);
        GlStateManager._bindTexture(texture);
        try {
            // Forge can have asked for a stencil already.
            if (stencilBits() > 0 || upgrade(target, texture)) {
                TEXTURES.add(texture);
                announce(target);
            }
        } finally {
            GlStateManager._bindTexture(boundTexture);
        }
    }

    /** Has to run before the depth texture is freed, since OpenGL hands its id to the next texture. */
    public static void forget(RenderTarget target) {
        TEXTURES.remove(target.getDepthTextureId());
    }

    private static boolean upgrade(RenderTarget target, int texture) {
        int drawFramebuffer = GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING);
        int readFramebuffer = GL11C.glGetInteger(GL30C.GL_READ_FRAMEBUFFER_BINDING);
        GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, target.frameBufferId);
        try {
            allocate(target, GL30C.GL_DEPTH32F_STENCIL8, GL30C.GL_DEPTH_STENCIL, GL30C.GL_FLOAT_32_UNSIGNED_INT_24_8_REV);
            attach(GL30C.GL_DEPTH_STENCIL_ATTACHMENT, texture);
            int status = GlStateManager.glCheckFramebufferStatus(GL30C.GL_FRAMEBUFFER);
            if (status == GL30C.GL_FRAMEBUFFER_COMPLETE) {
                clearStencil();
                return true;
            }
            LOGGER.warn("Portal stencil: a {}x{} render target does not take a stencil (status 0x{}) and keeps plain depth", target.width,
                target.height, Integer.toHexString(status));
            attach(GL30C.GL_DEPTH_STENCIL_ATTACHMENT, 0);
            allocate(target, GL30C.GL_DEPTH_COMPONENT32F, GL11C.GL_DEPTH_COMPONENT, GL11C.GL_FLOAT);
            attach(GL30C.GL_DEPTH_ATTACHMENT, texture);
            return false;
        } finally {
            GlStateManager._glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, drawFramebuffer);
            GlStateManager._glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, readFramebuffer);
        }
    }

    private static void allocate(RenderTarget target, int storage, int format, int type) {
        GlStateManager._texImage2D(GL11C.GL_TEXTURE_2D, 0, storage, target.width, target.height, 0, format, type, null);
    }

    private static void attach(int attachment, int texture) {
        GlStateManager._glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, attachment, GL11C.GL_TEXTURE_2D, texture, 0);
    }

    private static void clearStencil() {
        boolean scissor = GL11C.glIsEnabled(GL11C.GL_SCISSOR_TEST);
        GlStateManager._disableScissorTest();
        ApertureStencil.clear();
        if (scissor) {
            GlStateManager._enableScissorTest();
        }
    }

    private static int stencilBits() {
        return GL11C.glGetTexLevelParameteri(GL11C.GL_TEXTURE_2D, 0, GL30C.GL_TEXTURE_STENCIL_SIZE);
    }

    private static void announce(RenderTarget target) {
        if (!announced) {
            announced = true;
            LOGGER.info("Portal stencil: {} stencil bits on {}x{} render targets", stencilBits(), target.width, target.height);
        }
    }
}
