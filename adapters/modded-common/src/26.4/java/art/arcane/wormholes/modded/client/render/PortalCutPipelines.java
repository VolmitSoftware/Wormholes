package art.arcane.wormholes.modded.client.render;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.pipeline.variant.BlockRenderPipelineVariant;

import java.util.List;

/** The game's block pipelines a stencil view's cut caps draw with when no shader pack draws the layer, so the layer's clip plane and fog apply to them. */
public final class PortalCutPipelines implements PortalCutShading {
    public static final PortalCutPipelines INSTANCE = new PortalCutPipelines();

    private PortalCutPipelines() {
    }

    /** Every cap pipeline, compiled with the stencil pipelines so the first frame a cap draws compiles nothing. */
    public static List<RenderPipeline> all() {
        return List.of(pipeline(ChunkSectionLayer.SOLID), pipeline(ChunkSectionLayer.CUTOUT), pipeline(ChunkSectionLayer.TRANSLUCENT));
    }

    static GpuTextureView atlas() {
        return Minecraft.getInstance().getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).textureView();
    }

    @Override
    public PortalTerrainMaterials materials() {
        return PortalTerrainMaterials.VANILLA;
    }

    @Override
    public CompiledRenderPipeline begin(ChunkSectionLayer layer, RenderPass pass) {
        try (PortalShaderScope scope = PortalShaderScope.rendering()) {
            return PortalPasses.compiled(pipeline(layer), pass);
        }
    }

    @Override
    public void end() {
    }

    private static RenderPipeline pipeline(ChunkSectionLayer layer) {
        return PortalPipelines.block(switch (layer) {
            case SOLID -> BlockRenderPipelineVariant.SOLID;
            case CUTOUT -> BlockRenderPipelineVariant.CUTOUT;
            case TRANSLUCENT -> BlockRenderPipelineVariant.TRANSLUCENT;
        });
    }
}
