package art.arcane.wormholes.modded.client.world;

import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.wormholes.modded.mixin.client.ArrivalExtractorAccess;
import net.minecraft.client.Minecraft;
import net.minecraft.client.RotatingSectionStorage;
import net.minecraft.client.SectionUpdateTracker;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.RenderRegionCache;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection;
import net.minecraft.client.renderer.extract.LevelExtractor;
import net.minecraft.core.SectionPos;
import net.minecraft.world.phys.Vec3;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

public class StreamedArrivalTerrainTest extends MinecraftTestBase {
    private final Minecraft game = mock(Minecraft.class);
    private final RenderSection section = mock(RenderSection.class);
    private final SectionUpdateTracker updates = mock(SectionUpdateTracker.class);
    private final SectionUpdateTracker.SectionDirtyState state = mock(SectionUpdateTracker.SectionDirtyState.class);
    private final SectionPos center = SectionPos.of(70, 5, 6);

    @Before
    public void coldArrival() throws ReflectiveOperationException {
        game.level = mock(ClientLevel.class);
        game.player = mock(LocalPlayer.class);
        when(game.player.getEyePosition()).thenReturn(new Vec3(1125.5, 81.6, 101.0));
        var renderer = mock(LevelRenderer.class);
        var extractor = mock(LevelExtractor.class, withSettings().extraInterfaces(ArrivalExtractorAccess.class));
        var rendererField = Minecraft.class.getField("levelRenderer");
        rendererField.setAccessible(true);
        rendererField.set(game, renderer);
        var extractorField = Minecraft.class.getField("levelExtractor");
        extractorField.setAccessible(true);
        extractorField.set(game, extractor);
        var area = mock(ViewArea.class);
        when(renderer.viewArea()).thenReturn(area);
        when(((ArrivalExtractorAccess) extractor).wormholes$arrivalUpdates()).thenReturn(updates);
        when(area.getRenderSectionAt(center.origin())).thenReturn(section);
        when(section.getSectionNode()).thenReturn(center.asLong());
        when(section.getSectionMesh()).thenReturn(CompiledSectionMesh.UNCOMPILED);
        when(updates.getDirtyState(center.asLong())).thenReturn(state);
        when(game.level.hasChunk(center.x(), center.z())).thenReturn(true);
    }

    @Test
    public void lastSlotOfTheRotatingViewIsPreparedBeforeCrossing() {
        var storage = new RotatingSectionStorage<RenderSection>(0, 5, 5, (index, node) -> section);
        when(game.levelRenderer.viewArea().getSections()).thenReturn(storage);
        when(updates.hasAllNeighbors(game.level, center.asLong())).thenReturn(true);
        try (var regions = mockConstruction(RenderRegionCache.class)) {
            StreamedArrivalTerrain.rebuild(game.level, game.levelRenderer.viewArea(), updates);
            verify(regions.constructed().getFirst()).createRegion(game.level, center.asLong());
            verify(section).compileAsync(any());
            verify(state).setNotDirty();
        }
    }

    @Test
    public void cancelledBuildIsRetriedEvenWithACleanTrackerAndStopsOnceReady() {
        when(updates.hasAllNeighbors(game.level, center.asLong())).thenReturn(true);
        try (var regions = mockConstruction(RenderRegionCache.class)) {
            assertTrue(StreamedArrivalTerrain.recover(game, 40));
            verify(regions.constructed().getFirst()).createRegion(game.level, center.asLong());
            verify(section).compileAsync(any());
            verify(state).setNotDirty();
            when(section.getSectionMesh()).thenReturn(CompiledSectionMesh.EMPTY);
            assertFalse(StreamedArrivalTerrain.recover(game, 36));
        }
    }

    @Test
    public void pendingLightsGetTimeToArriveBeforeAProvisionalBuild() {
        try (var regions = mockConstruction(RenderRegionCache.class)) {
            assertTrue(StreamedArrivalTerrain.recover(game, 40));
            verify(section, never()).compileAsync(any());
            assertTrue(StreamedArrivalTerrain.recover(game, 20));
            verify(section).compileAsync(any());
            verify(state, never()).setNotDirty();
        }
    }
}
