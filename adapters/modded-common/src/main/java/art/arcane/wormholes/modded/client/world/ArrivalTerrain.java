package art.arcane.wormholes.modded.client.world;

import art.arcane.wormholes.modded.client.render.WormholesRenderers;
import art.arcane.wormholes.modded.mixin.client.ArrivalExtractorAccess;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.world.phys.Vec3;

import java.util.function.Consumer;

/** The terrain one scene compiles ahead of an arrival. */
final class ArrivalTerrain {
    static final boolean METAL = WormholesRenderers.installed(WormholesRenderers.METAL_SHADERS);
    private static final boolean SODIUM = WormholesRenderers.installed(WormholesRenderers.SODIUM);

    private MetalArrivalTerrain metal;

    static boolean supported() {
        return SODIUM || METAL;
    }

    static boolean compiling(SectionRenderDispatcher.RenderSection section, boolean submitted) {
        // This renderer cancels the previous compile on resubmission and exposes no task status.
        return submitted;
    }

    /** Compiles around {@code eye}; {@code sodium} does it when Sodium owns the terrain. */
    void prepare(SceneEngine engine, Vec3 eye, Consumer<LevelRenderer> sodium) {
        if (!METAL) {
            LevelScenes.show(engine.level(), () -> {
                engine.settle();
                sodium.accept(engine.renderer());
            });
            return;
        }
        engine.settle();
        if (metal == null) {
            metal = new MetalArrivalTerrain();
        }
        metal.prepare(engine.level(), engine.renderer(), ((ArrivalExtractorAccess) engine.extractor()).wormholes$arrivalUpdates(), eye,
            Minecraft.getInstance().player.tickCount);
    }

    void tick() {
    }

    void clear() {
        metal = null;
    }
}
