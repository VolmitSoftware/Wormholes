package art.arcane.wormholes.modded.client.world;

import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.wormholes.modded.mixin.client.ArrivalExtractorAccess;
import net.minecraft.client.Camera;
import net.minecraft.client.Options;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.extract.LevelExtractor;
import org.junit.Test;
import org.mockito.InOrder;

import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

public class ClientWorldLoaderPendingTerrainTest extends MinecraftTestBase {
    private final LevelExtractor extractor = mock(LevelExtractor.class, withSettings().extraInterfaces(ArrivalExtractorAccess.class));
    private final ArrivalExtractorAccess pending = (ArrivalExtractorAccess) extractor;
    private final LevelRenderer renderer = mock(LevelRenderer.class);
    private final ClientLevel level = mock(ClientLevel.class);
    private final Options options = mock(Options.class);
    private final Camera camera = mock(Camera.class);
    private final BlockColors colors = mock(BlockColors.class);

    @Test
    public void pendingResetAndInvalidationRunInExtractOrderAndAreConsumed() {
        when(pending.wormholes$arrivalLevelPending()).thenReturn(true);
        when(pending.wormholes$arrivalGeometryPending()).thenReturn(true);

        ClientWorldLoader.settlePendingTerrain(extractor, renderer, level, options, camera, colors);

        InOrder order = inOrder(renderer);
        order.verify(renderer).resetLevelRenderData();
        order.verify(renderer).invalidateCompiledGeometry(level, options, camera, colors);
        verify(pending).wormholes$arrivalLevelReset(false);
        verify(pending).wormholes$arrivalGeometryReset(false);
    }

    @Test
    public void pendingInvalidationAloneLeavesTheLevelRenderDataInPlace() {
        when(pending.wormholes$arrivalGeometryPending()).thenReturn(true);

        ClientWorldLoader.settlePendingTerrain(extractor, renderer, level, options, camera, colors);

        verify(renderer, never()).resetLevelRenderData();
        verify(renderer).invalidateCompiledGeometry(level, options, camera, colors);
        verify(pending).wormholes$arrivalGeometryReset(false);
        verify(pending, never()).wormholes$arrivalLevelReset(false);
    }

    @Test
    public void settledRendererIsLeftAlone() {
        ClientWorldLoader.settlePendingTerrain(extractor, renderer, level, options, camera, colors);

        verifyNoInteractions(renderer, level, options, camera, colors);
        verify(pending, never()).wormholes$arrivalGeometryReset(false);
        verify(pending, never()).wormholes$arrivalLevelReset(false);
    }
}
