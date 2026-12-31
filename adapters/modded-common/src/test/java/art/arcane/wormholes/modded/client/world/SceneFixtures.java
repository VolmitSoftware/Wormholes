package art.arcane.wormholes.modded.client.world;

import art.arcane.wormholes.modded.mixin.client.ArrivalExtractorAccess;
import art.arcane.wormholes.modded.mixin.client.SceneExtractorAccess;
import art.arcane.wormholes.modded.mixin.client.SceneLevelRendererAccess;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.extract.LevelExtractor;
import net.minecraft.client.renderer.state.level.LevelRenderState;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;

/** Registers scenes with mocked engines, which no test can build for real. */
public final class SceneFixtures {
    private SceneFixtures() {
    }

    public static LevelScene scene(ClientLevel level, LevelRenderer renderer, LevelExtractor extractor) {
        LevelScene scene = new LevelScene(level);
        scene.use(renderer, extractor, new LevelRenderState(), 0, 0);
        SceneRegistry.SCENES.put(level, scene);
        return scene;
    }

    public static LevelRenderer renderer() {
        return mock(LevelRenderer.class, withSettings().extraInterfaces(SceneLevelRendererAccess.class));
    }

    public static LevelExtractor extractor() {
        return mock(LevelExtractor.class, withSettings().extraInterfaces(ArrivalExtractorAccess.class, SceneExtractorAccess.class));
    }

    /** Forgets every scene without touching its engine. */
    public static void clear() {
        SceneRegistry.SCENES.clear();
        SceneRegistry.main = null;
    }
}
