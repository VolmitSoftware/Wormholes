package art.arcane.wormholes.modded.client.render;

import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;

/** The programs a stencil view's cut caps draw with in the layer's terrain pass, and the vertex materials those programs read. */
public interface PortalCutShading {
    /** The materials cap vertices are built with, or null while the programs have none to give. */
    PortalTerrainMaterials materials();

    /** Selects the program for {@code layer}, or returns null when it has none; every call is followed by {@link #end()}. */
    CompiledRenderPipeline begin(ChunkSectionLayer layer, RenderPass pass);

    void end();
}
