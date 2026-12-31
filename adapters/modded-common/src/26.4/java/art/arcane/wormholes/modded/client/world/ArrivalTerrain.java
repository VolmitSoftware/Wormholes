package art.arcane.wormholes.modded.client.world;

import art.arcane.wormholes.modded.client.render.WormholesRenderers;
import art.arcane.wormholes.modded.client.render.stencil.PortalBackends;
import art.arcane.wormholes.modded.mixin.client.ArrivalExtractorAccess;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.world.phys.Vec3;

import java.util.function.Consumer;

/** The terrain one scene compiles ahead of an arrival. */
final class ArrivalTerrain {
    private static final boolean SODIUM = WormholesRenderers.installed(WormholesRenderers.SODIUM);

    private StreamedArrivalTerrain streamed;

    static boolean supported() {
        return SODIUM || !PortalBackends.decision().stencilViews();
    }

    static boolean compiling(SectionRenderDispatcher.RenderSection section, boolean submitted) {
        return section.hasCompileTaskScheduled();
    }

    /** Compiles around {@code eye}; {@code sodium} does it when Sodium owns the terrain. */
    void prepare(SceneEngine engine, Vec3 eye, Consumer<LevelRenderer> sodium) {
        if (SODIUM) {
            LevelScenes.show(engine.level(), () -> {
                engine.settle();
                sodium.accept(engine.renderer());
            });
            return;
        }
        engine.settle();
        if (streamed == null) {
            streamed = new StreamedArrivalTerrain();
        }
        streamed.prepare(engine.level(), engine.renderer(), ((ArrivalExtractorAccess) engine.extractor()).wormholes$arrivalUpdates(), eye);
    }

    void tick() {
        if (streamed != null) {
            streamed.endTick();
        }
    }

    void clear() {
        streamed = null;
    }
}
