package art.arcane.wormholes.modded.client.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.backend.opengl.FrameBufferAttachment;
import com.mojang.renderpearl.backend.opengl.GlStateManager;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL30C;

/**
 * Copies depth textures that carry the portal stencil. The 26.4 OpenGL encoder binds such a texture to the depth and stencil
 * attachment points separately and its copy fails with GL_INVALID_VALUE on macOS, so these copies bind it once as the depth-stencil
 * attachment and blit both aspects here. Depth textures without stencil keep the device's own copy. The encoder routes its own
 * depth-stencil copies here too, since the portal stencil widens the main depth target that other mods copy.
 */
public final class PortalDepthCopy implements AutoCloseable {
    private int readFramebuffer;
    private int drawFramebuffer;

    /** Copies depth, and stencil when the source has it, from the origin of one texture to the other. */
    public void copy(GpuTexture source, GpuTexture destination, int width, int height) {
        copy(source, destination, 0, 0, width, height);
    }

    public void copy(GpuTexture source, GpuTexture destination, int x, int y, int width, int height) {
        if (!copyDepthStencil(source, destination, x, y, x, y, width, height)) {
            RenderSystem.getDevice().createCommandEncoder().copyTextureToTexture(source, destination, 0, x, y, x, y, width, height);
        }
    }

    /** Blits both aspects of a depth-stencil region when both textures carry stencil; false leaves the copy to the caller. */
    public boolean copyDepthStencil(GpuTexture source, GpuTexture destination, int destX, int destY, int sourceX, int sourceY,
                                    int width, int height) {
        if (!source.getFormat().hasStencilAspect() || !destination.getFormat().hasStencilAspect()
            || !(source instanceof FrameBufferAttachment) || !(destination instanceof FrameBufferAttachment)) {
            return false;
        }
        blit(source, destination, destX, destY, sourceX, sourceY, width, height, width, height,
            GL11C.GL_DEPTH_BUFFER_BIT | GL11C.GL_STENCIL_BUFFER_BIT);
        return true;
    }

    /** Copies only the stencil aspect between two depth-stencil textures on the OpenGL device. */
    public void copyStencil(GpuTexture source, GpuTexture destination, int width, int height) {
        blit(source, destination, 0, 0, 0, 0, width, height, source.getWidth(0), source.getHeight(0), GL11C.GL_STENCIL_BUFFER_BIT);
    }

    public void copyStencil(GpuTexture source, GpuTexture destination, int x, int y, int width, int height) {
        blit(source, destination, x, y, x, y, width, height, width, height, GL11C.GL_STENCIL_BUFFER_BIT);
    }

    private void blit(GpuTexture source, GpuTexture destination, int destX, int destY, int sourceX, int sourceY, int width, int height,
                      int sourceWidth, int sourceHeight, int mask) {
        GlStateManager state = PortalGlState.manager();
        int previousRead = state.getFrameBuffer(GL30C.GL_READ_FRAMEBUFFER);
        int previousDraw = state.getFrameBuffer(GL30C.GL_DRAW_FRAMEBUFFER);
        if (readFramebuffer == 0) {
            readFramebuffer = depthOnlyFramebuffer(state);
        }
        if (drawFramebuffer == 0) {
            drawFramebuffer = depthOnlyFramebuffer(state);
        }
        attach(state, GL30C.GL_READ_FRAMEBUFFER, readFramebuffer, source);
        attach(state, GL30C.GL_DRAW_FRAMEBUFFER, drawFramebuffer, destination);
        state._disableScissorTest();
        GL30C.glBlitFramebuffer(sourceX, sourceY, sourceX + sourceWidth, sourceY + sourceHeight,
            destX, destY, destX + width, destY + height, mask, GL11C.GL_NEAREST);
        state._glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, previousRead);
        state._glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, previousDraw);
    }

    private static void attach(GlStateManager state, int binding, int framebuffer, GpuTexture depth) {
        state._glBindFramebuffer(binding, framebuffer);
        GL30C.glFramebufferTexture2D(binding, GL30C.GL_DEPTH_STENCIL_ATTACHMENT, GL11C.GL_TEXTURE_2D, ((FrameBufferAttachment) depth).glId(), 0);
    }

    private static int depthOnlyFramebuffer(GlStateManager state) {
        int previousRead = state.getFrameBuffer(GL30C.GL_READ_FRAMEBUFFER);
        int previousDraw = state.getFrameBuffer(GL30C.GL_DRAW_FRAMEBUFFER);
        int framebuffer = GL30C.glGenFramebuffers();
        state._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, framebuffer);
        GL11C.glDrawBuffer(GL11C.GL_NONE);
        GL11C.glReadBuffer(GL11C.GL_NONE);
        state._glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, previousRead);
        state._glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, previousDraw);
        return framebuffer;
    }

    @Override
    public void close() {
        if (readFramebuffer != 0) {
            PortalGlState.manager()._glDeleteFramebuffers(readFramebuffer);
            readFramebuffer = 0;
        }
        if (drawFramebuffer != 0) {
            PortalGlState.manager()._glDeleteFramebuffers(drawFramebuffer);
            drawFramebuffer = 0;
        }
    }
}
