package art.arcane.wormholes.modded.client.world;

import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.wormholes.modded.client.ClientRenderAccess;
import art.arcane.wormholes.modded.client.render.sodium.SodiumSectionSearch;
import art.arcane.wormholes.modded.mixin.client.ArrivalExtractorAccess;
import art.arcane.wormholes.modded.mixin.client.SceneFogAccess;
import art.arcane.wormholes.modded.mixin.client.SceneMinecraftAccess;
import art.arcane.wormholes.modded.mixin.client.PreparedLevelAccess;
import com.mojang.blaze3d.pipeline.RenderTarget;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.extract.LevelExtractor;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.world.phys.Vec3;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;

import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

public class ClientArrivalRendererTransactionTest extends MinecraftTestBase {
    @Before
    @After
    public void clearScenes() {
        SceneFixtures.clear();
    }

    @Test
    public void preparingThenCrossingInOneFrameEndsEachRendererOnceEvenOnReversal() {
        ClientLevel first = mock(ClientLevel.class);
        ClientLevel second = mock(ClientLevel.class);
        LevelScene source = SceneFixtures.scene(first, SceneFixtures.renderer(), SceneFixtures.extractor());
        LevelScene destination = SceneFixtures.scene(second, SceneFixtures.renderer(), SceneFixtures.extractor());
        LevelScene other = SceneFixtures.scene(mock(ClientLevel.class), SceneFixtures.renderer(), SceneFixtures.extractor());
        SceneRegistry.main = first;
        destination.drawn();
        other.drawn();
        SceneRegistry.main = second;
        // Vanilla calls endFrame on the newly installed renderer immediately before the hook.
        destination.renderer().endFrame();
        LevelScenes.endFrame();
        verify(destination.renderer()).endFrame();
        verify(other.renderer()).endFrame();
        verify(source.renderer(), never()).endFrame();

        source.drawn();
        destination.drawn();
        SceneRegistry.main = first;
        source.renderer().endFrame();
        LevelScenes.endFrame();
        LevelScenes.endFrame();
        verify(source.renderer()).endFrame();
        verify(destination.renderer(), times(2)).endFrame();
        verify(other.renderer()).endFrame();
    }

    @Test
    public void arrivalTerrainBuildsInsideItsOwnRendererScope() {
        Minecraft minecraft = mock(Minecraft.class, withSettings().extraInterfaces(SceneMinecraftAccess.class));
        ClientLevel prepared = mock(ClientLevel.class);
        LevelRenderer incoming = SceneFixtures.renderer();
        SceneFixtures.scene(prepared, incoming, SceneFixtures.extractor());
        SceneRegistry.main = mock(ClientLevel.class);
        try (MockedStatic<Minecraft> singleton = mockStatic(Minecraft.class);
             MockedStatic<SodiumSectionSearch> discovery = mockStatic(SodiumSectionSearch.class);
             MockedStatic<ClientRenderAccess> render = mockStatic(ClientRenderAccess.class)) {
            singleton.when(Minecraft::getInstance).thenReturn(minecraft);
            render.when(() -> ClientRenderAccess.mainCamera(minecraft)).thenReturn(mock(Camera.class));
            LevelScenes.show(prepared, () -> SceneArrivals.prepare(prepared, Vec3.ZERO));
            discovery.verify(() -> SodiumSectionSearch.prepareArrival(incoming, Vec3.ZERO));
        }
    }

    @Test
    public void aFailedInstallationRestoresTheOriginalEnginesWithoutDisposingThem() {
        Minecraft minecraft = mock(Minecraft.class, withSettings().extraInterfaces(SceneMinecraftAccess.class));
        ClientLevel source = mock(ClientLevel.class, withSettings().extraInterfaces(PreparedLevelAccess.class));
        ClientLevel prepared = mock(ClientLevel.class, withSettings().extraInterfaces(PreparedLevelAccess.class));
        LevelExtractor sourceExtractor = SceneFixtures.extractor();
        LevelExtractor preparedExtractor = SceneFixtures.extractor();
        LevelScene original = SceneFixtures.scene(source, SceneFixtures.renderer(), sourceExtractor);
        LevelScene incoming = SceneFixtures.scene(prepared, SceneFixtures.renderer(), preparedExtractor);
        LevelRenderState mainState = original.state();
        LevelRenderState preparedState = incoming.state();
        LevelAtmosphere atmosphere = mock(LevelAtmosphere.class);
        original.atmosphere(atmosphere);
        SceneRegistry.main = source;
        when(((PreparedLevelAccess) source).wormholes$extractor()).thenReturn(sourceExtractor);
        doThrow(new IllegalStateException("lightmap installation failed")).doNothing().when(atmosphere).install();
        try (MockedStatic<Minecraft> singleton = mockStatic(Minecraft.class);
             MockedStatic<ClientRenderAccess> render = mockStatic(ClientRenderAccess.class);
             MockedStatic<SceneFogAccess> fog = mockStatic(SceneFogAccess.class)) {
            singleton.when(Minecraft::getInstance).thenReturn(minecraft);
            render.when(() -> ClientRenderAccess.mainTarget(minecraft)).thenReturn(mock(RenderTarget.class));
            assertThrows(IllegalStateException.class, () -> SceneArrivals.adopt(prepared, source, Vec3.ZERO));
        }
        assertSame(source, LevelScenes.mainLevel());
        assertSame(original, SceneRegistry.SCENES.get(source));
        assertSame(incoming, SceneRegistry.SCENES.get(prepared));
        assertSame(mainState, original.state());
        assertSame(preparedState, incoming.state());
        assertSame(prepared, incoming.level());
        verify((SceneMinecraftAccess) minecraft).wormholes$levelRenderer(original.renderer());
        verify((SceneMinecraftAccess) minecraft).wormholes$levelExtractor(sourceExtractor);
        verify((PreparedLevelAccess) source).wormholes$extractor(sourceExtractor);
        verify((ArrivalExtractorAccess) preparedExtractor).wormholes$arrivalLevel(prepared);
        verify(atmosphere, times(2)).install();
        verify(original.renderer(), never()).close();
        verify(incoming.renderer(), never()).close();
    }
}
