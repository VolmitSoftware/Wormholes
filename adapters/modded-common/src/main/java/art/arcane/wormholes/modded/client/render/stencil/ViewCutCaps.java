package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.wormholes.modded.client.render.PortalCutPipelines;
import art.arcane.wormholes.modded.client.render.PortalCutStencilCaps;
import art.arcane.wormholes.modded.client.render.iris.IrisCutShading;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.textures.GpuSampler;

/** The faces that close blocks cut by the plane of an opening. */
public final class ViewCutCaps {
    private ViewCutCaps() {
    }

    public static boolean present(PortalLayer layer) {
        return PortalCutStencilCaps.instance().hasCaps(layer.capKey(), layer.level());
    }

    /**
     * Draws the cut caps of the view layer the game's level renderer is drawing, if any, into its terrain pass: solid
     * and cutout caps after the solid terrain, translucent caps after the translucent terrain; with a shader pack drawing
     * the layer, into its gbuffers with the pack's terrain programs.
     */
    public static void draw(RenderPass pass, GpuSampler atlasSampler, boolean translucent) {
        PortalLayer layer = PortalViewRenderer.instance().layer();
        if (layer == null || layer.view().surface().geometry().mirror()) {
            return;
        }
        PortalView view = layer.view();
        PortalCutStencilCaps.instance().draw(layer.capKey(), layer.level(), layer.worldClipPlane(),
            view.toDestination().box(view.surface().area()), layer.camera().pos, layer.camera().viewRotationMatrix, atlasSampler, pass, translucent,
            PortalBackends.pipeline().deferred() ? IrisCutShading.INSTANCE : PortalCutPipelines.INSTANCE);
    }

    static void clear() {
        PortalCutStencilCaps.instance().clear();
    }
}
