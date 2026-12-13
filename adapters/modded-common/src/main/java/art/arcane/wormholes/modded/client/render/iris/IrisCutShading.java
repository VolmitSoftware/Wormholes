package art.arcane.wormholes.modded.client.render.iris;

import art.arcane.wormholes.modded.client.render.PortalCutShading;
import art.arcane.wormholes.modded.client.render.PortalTerrainMaterials;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.pipeline.WorldRenderingPhase;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;

/**
 * Cut caps of a stencil view drawn while a shader pack renders the layer: the pack's terrain programs in its gbuffer pass,
 * through the same pipelines the streamed views' terrain uses, so the pack lights a cap as the terrain around it.
 */
public final class IrisCutShading implements PortalCutShading {
    public static final IrisCutShading INSTANCE = new IrisCutShading();

    private IrisRenderingPipeline drawing;
    private WorldRenderingPhase previous;

    private IrisCutShading() {
    }

    @Override
    public PortalTerrainMaterials materials() {
        return IrisMeshMaterials.current();
    }

    @Override
    public CompiledRenderPipeline begin(ChunkSectionLayer layer, RenderPass pass) {
        if (!(Iris.getPipelineManager().getPipelineNullable() instanceof IrisRenderingPipeline pipeline)) {
            return null;
        }
        drawing = pipeline;
        previous = pipeline.getPhase();
        pipeline.setPhase(IrisMeshTerrain.phase(layer));
        return IrisMeshTerrain.compiled(layer, false);
    }

    @Override
    public void end() {
        if (drawing != null) {
            drawing.setPhase(previous);
            drawing = null;
            previous = null;
        }
    }
}
