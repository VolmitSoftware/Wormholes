package art.arcane.wormholes.modded.client.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.texture.TextureAtlas;

import java.util.List;

/** The game's block pipelines a stencil view's cut caps draw with when no shader pack draws the layer, so the layer's clip plane and fog apply to them. */
public final class PortalCutPipelines implements PortalCutShading {
    public static final PortalCutPipelines INSTANCE = new PortalCutPipelines();

    private PortalCutPipelines() {
    }

    /** Every cap pipeline, compiled with the stencil pipelines so the first frame a cap draws compiles nothing. */
    public static List<RenderPipeline> all() {
        return List.of(RenderPipelines.SOLID_BLOCK, RenderPipelines.CUTOUT_BLOCK, RenderPipelines.TRANSLUCENT_BLOCK);
    }

    static GpuTextureView atlas() {
        return Minecraft.getInstance().getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).getTextureView();
    }

    @Override
    public PortalTerrainMaterials materials() {
        return PortalTerrainMaterials.VANILLA;
    }

    @Override
    public CompiledRenderPipeline begin(ChunkSectionLayer layer, RenderPass pass) {
        try (PortalShaderScope scope = PortalShaderScope.rendering()) {
            return RenderSystem.getCompiledPipeline(switch (layer) {
                case SOLID -> RenderPipelines.SOLID_BLOCK;
                case CUTOUT -> RenderPipelines.CUTOUT_BLOCK;
                case TRANSLUCENT -> RenderPipelines.TRANSLUCENT_BLOCK;
            });
        }
    }

    @Override
    public void end() {
    }
}
