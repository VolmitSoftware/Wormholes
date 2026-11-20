package art.arcane.wormholes.modded.client.render.dh;

import art.arcane.wormholes.modded.mixin.client.IrisPortalDhInternalAccess;
import net.irisshaders.iris.gl.IrisRenderSystem;
import net.irisshaders.iris.gl.framebuffer.GlFramebuffer;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL30C;

/**
 * Keeps a shaded view pipeline's Distant Horizons framebuffers on DH's depth texture. Iris moves the depth attachment
 * of every framebuffer its render targets own, the DH ones included, to the new main depth texture whenever the main
 * target's depth buffer changes, and attaches DH's again only when DH hands it a different texture. A view pipeline
 * changes targets while DH keeps its texture, so its LODs would write their depth into the view's terrain depth: the
 * terrain drawn after them fails the depth test there, and the pack lights the LOD colours as that terrain, a band of
 * dark LOD shapes along the horizon. Render thread only; Iris and Distant Horizons must both be present.
 */
final class DhPackFramebuffers {
    private DhPackFramebuffers() {
    }

    /** Puts DH's depth texture back on the framebuffers of {@code compat}, a pipeline's {@code DHCompatInternal}. */
    static void reattach(Object compat) {
        IrisPortalDhInternalAccess internal = (IrisPortalDhInternalAccess) compat;
        int depth = internal.wormholes$storedDepthTex();
        if (depth <= 0) {
            return;
        }
        for (GlFramebuffer framebuffer : new GlFramebuffer[] {internal.wormholes$terrainFramebuffer(),
            internal.wormholes$waterFramebuffer(), internal.wormholes$genericFramebuffer()}) {
            if (framebuffer != null) {
                // The game's depth texture carries stencil and sits on the combined attachment; DH's has none and
                // goes on the depth attachment alone, which would leave the game's stencil attached beside it.
                IrisRenderSystem.framebufferTexture2D(framebuffer.getId(), GL30C.GL_FRAMEBUFFER, GL30C.GL_DEPTH_STENCIL_ATTACHMENT,
                    GL11C.GL_TEXTURE_2D, 0, 0);
                framebuffer.addDepthAttachment(depth);
            }
        }
    }
}
