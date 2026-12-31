package art.arcane.wormholes.modded.client.world;

import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.wormholes.modded.client.ClientRenderAccess;
import art.arcane.wormholes.modded.mixin.client.ArrivalExtractorAccess;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.extract.LevelExtractor;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.InOrder;
import org.mockito.MockedStatic;

import java.lang.reflect.Field;

import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

public class LevelScenesPendingTerrainTest extends MinecraftTestBase {
    private final LevelExtractor extractor = mock(LevelExtractor.class, withSettings().extraInterfaces(ArrivalExtractorAccess.class));
    private final ArrivalExtractorAccess pending = (ArrivalExtractorAccess) extractor;
    private final LevelRenderer renderer = mock(LevelRenderer.class);
    private final ClientLevel level = mock(ClientLevel.class);
    private final Options options = mock(Options.class);
    private final Camera camera = mock(Camera.class);
    private final BlockColors colors = mock(BlockColors.class);
    private final Minecraft minecraft = mock(Minecraft.class);
    private final LevelScene scene = SceneFixtures.scene(level, renderer, extractor);

    @Before
    public void openGame() throws ReflectiveOperationException {
        Field field = Minecraft.class.getDeclaredField("options");
        field.setAccessible(true);
        field.set(minecraft, options);
        when(minecraft.getBlockColors()).thenReturn(colors);
    }

    @After
    public void clearScenes() {
        SceneFixtures.clear();
    }

    @Test
    public void pendingResetAndInvalidationRunInExtractOrderAndAreConsumed() {
        when(pending.wormholes$arrivalLevelPending()).thenReturn(true);
        when(pending.wormholes$arrivalGeometryPending()).thenReturn(true);

        settle();

        InOrder order = inOrder(renderer);
        order.verify(renderer).resetLevelRenderData();
        order.verify(renderer).invalidateCompiledGeometry(level, options, camera, colors);
        verify(pending).wormholes$arrivalLevelReset(false);
        verify(pending).wormholes$arrivalGeometryReset(false);
    }

    @Test
    public void pendingInvalidationAloneLeavesTheLevelRenderDataInPlace() {
        when(pending.wormholes$arrivalGeometryPending()).thenReturn(true);

        settle();

        verify(renderer, never()).resetLevelRenderData();
        verify(renderer).invalidateCompiledGeometry(level, options, camera, colors);
        verify(pending).wormholes$arrivalGeometryReset(false);
        verify(pending, never()).wormholes$arrivalLevelReset(false);
    }

    @Test
    public void settledRendererIsLeftAlone() {
        settle();

        verifyNoInteractions(renderer, level, options, camera, colors);
        verify(pending, never()).wormholes$arrivalGeometryReset(false);
        verify(pending, never()).wormholes$arrivalLevelReset(false);
    }

    private void settle() {
        try (MockedStatic<Minecraft> singleton = mockStatic(Minecraft.class); MockedStatic<ClientRenderAccess> render = mockStatic(ClientRenderAccess.class)) {
            singleton.when(Minecraft::getInstance).thenReturn(minecraft);
            render.when(() -> ClientRenderAccess.mainCamera(minecraft)).thenReturn(camera);
            scene.settle();
        }
    }
}
