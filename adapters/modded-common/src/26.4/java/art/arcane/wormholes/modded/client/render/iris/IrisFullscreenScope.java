package art.arcane.wormholes.modded.client.render.iris;

import art.arcane.wormholes.modded.client.render.PortalShaderScope;
import art.arcane.wormholes.modded.client.render.WormholesRenderers;
import art.arcane.wormholes.modded.client.render.stencil.PortalStencilRenderer;
import com.mojang.renderpearl.backend.opengl.GlStateManager;
import net.irisshaders.iris.gl.IrisRenderSystem;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL30C;

public final class IrisFullscreenScope implements AutoCloseable {
    private static final IrisFullscreenScope INACTIVE = new IrisFullscreenScope(null);

    private final State state;

    private IrisFullscreenScope(State state) {
        this.state = state;
    }

    public static IrisFullscreenScope open() {
        if (!WormholesRenderers.openGl() || !PortalStencilRenderer.instance().nested() && !PortalShaderScope.isRendering()) {
            return INACTIVE;
        }
        IrisFullscreenScope scope = new IrisFullscreenScope(new State(IrisClipPlanes.capture(), GL11C.glGetInteger(GL11C.GL_FRONT_FACE),
            GL11C.glIsEnabled(GL11C.GL_CULL_FACE)));
        for (int distance = 0; distance < 8; distance++) {
            GL11C.glDisable(GL30C.GL_CLIP_DISTANCE0 + distance);
        }
        GL11C.glFrontFace(GL11C.GL_CCW);
        IrisRenderSystem.getGlStateManager()._disableCull();
        return scope;
    }

    @Override
    public void close() {
        if (state == null) {
            return;
        }
        try {
            state.clipping().restore();
        } finally {
            GL11C.glFrontFace(state.frontFace());
            GlStateManager stateManager = IrisRenderSystem.getGlStateManager();
            if (state.culling()) {
                stateManager._enableCull();
            } else {
                stateManager._disableCull();
            }
        }
    }

    private record State(IrisClipPlanes.State clipping, int frontFace, boolean culling) {
    }
}
