package art.arcane.wormholes.modded.client.render.sodium;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
import net.caffeinemc.mods.sodium.client.SodiumClientMod;
import net.caffeinemc.mods.sodium.client.render.chunk.shader.ShaderCompilationParameters;
import net.caffeinemc.mods.sodium.client.render.chunk.shader.SodiumTerrainPipelines;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.DefaultTerrainRenderPasses;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.TerrainRenderPass;
import net.caffeinemc.mods.sodium.client.render.chunk.vertex.format.ChunkMeshFormats;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.oit.OitStage;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * The pipelines the world's terrain passes ask for, so an arrival compiles the ones its terrain will draw before the frame that
 * first draws them. A pass the departure never drew (such as translucent terrain) keeps the variant the world asked for.
 */
public final class SodiumTerrainPrograms {
    private static final Set<Variant> REQUESTED = new LinkedHashSet<>();
    private static final Set<Variant> COMPILED = new HashSet<>();

    private SodiumTerrainPrograms() {
    }

    public static void requested(TerrainRenderPass pass, OitStage stage, boolean waterMask, RenderPassLayout.Subpass subpass) {
        Minecraft minecraft = Minecraft.getInstance();
        REQUESTED.add(new Variant(new ShaderCompilationParameters(pass, stage, minecraft.options.improvedFog().get(),
            minecraft.gameRenderer.useImprovedTransparency(), waterMask, SodiumClientMod.options().performance.useSphericalRenderFog,
            ChunkMeshFormats.getCurrent()), subpass));
    }

    /** Compiles one variant for a pass in {@code draws} that has not been compiled here yet; true once none remain. */
    static boolean compileNext(boolean[] draws) {
        RenderSystem.assertOnRenderThread();
        for (Variant variant : REQUESTED) {
            if (!draws[DefaultTerrainRenderPasses.getPassIndex(variant.parameters().pass())] || COMPILED.contains(variant)) {
                continue;
            }
            RenderSystem.getCompiledPipeline(SodiumTerrainPipelines.compileProgram(variant.parameters()), variant.subpass());
            COMPILED.add(variant);
            return false;
        }
        return true;
    }

    private record Variant(ShaderCompilationParameters parameters, RenderPassLayout.Subpass subpass) {
    }
}
