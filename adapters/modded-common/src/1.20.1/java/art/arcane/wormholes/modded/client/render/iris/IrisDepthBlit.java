package art.arcane.wormholes.modded.client.render.iris;

import com.mojang.blaze3d.platform.GlStateManager;
import net.irisshaders.iris.gl.framebuffer.GlFramebuffer;
import net.irisshaders.iris.gl.texture.DepthCopyStrategy;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL30C;

/** Copies a depth buffer with a framebuffer blit of the depth bit alone. */
final class IrisDepthBlit implements DepthCopyStrategy {
    @Override
    public boolean needsDestFramebuffer() {
        return true;
    }

    @Override
    public void copy(GlFramebuffer sourceFb, int sourceTexture, GlFramebuffer destFb, int destTexture, int width, int height) {
        GlStateManager._glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, sourceFb.getId());
        GlStateManager._glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, destFb.getId());
        GL30C.glBlitFramebuffer(0, 0, width, height, 0, 0, width, height, GL11C.GL_DEPTH_BUFFER_BIT, GL11C.GL_NEAREST);
    }
}
