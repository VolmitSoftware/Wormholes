package art.arcane.wormholes.modded.client.world;

import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.wormholes.modded.mixin.client.ArrivalExtractorAccess;
import net.minecraft.client.Minecraft;
import net.minecraft.client.RotatingSectionStorage;
import net.minecraft.client.SectionUpdateTracker;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.RenderRegionCache;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection;
import net.minecraft.client.renderer.extract.LevelExtractor;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.Vec3;
import org.junit.Before;
import org.junit.Test;

import static net.minecraft.world.level.chunk.status.ChunkStatus.FULL;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

public class StreamedArrivalTerrainTest extends MinecraftTestBase {
    private final Minecraft game = mock(Minecraft.class);
    private final ClientChunkCache chunks = mock(ClientChunkCache.class);
    private final LevelChunk column = mock(LevelChunk.class);
    private final LevelChunkSection blocks = mock(LevelChunkSection.class);
    private final RenderSection section = mock(RenderSection.class);
    private final SectionUpdateTracker updates = mock(SectionUpdateTracker.class);
    private final SectionUpdateTracker.SectionDirtyState state = mock(SectionUpdateTracker.SectionDirtyState.class);
    private final SectionPos center = SectionPos.of(70, 5, 6);

    // Keep the real rotating section and mesh publication, without allocating a GPU buffer pool.
    private static final class OfflineSection extends RenderSection {
        private boolean scheduled;

        OfflineSection(SectionRenderDispatcher dispatcher, int index, long node) {
            dispatcher.super(index, node);
        }

        @Override
        public void reset() {
            sectionMesh.set(CompiledSectionMesh.UNCOMPILED);
            scheduled = false;
        }

        @Override
        public void compileAsync(RenderSectionRegion region) {
            scheduled = true;
        }

        @Override
        public boolean hasCompileTaskScheduled() {
            return scheduled;
        }
    }

    @Before
    public void coldArrival() throws ReflectiveOperationException {
        game.level = mock(ClientLevel.class);
        when(game.level.getChunkSource()).thenReturn(chunks);
        when(chunks.getChunk(center.x(), center.z(), FULL, false)).thenReturn(column);
        when(column.getSections()).thenReturn(new LevelChunkSection[] {blocks});
        when(game.level.getMinSectionY()).thenReturn(center.y());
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
        var storage = new RotatingSectionStorage<RenderSection>(0, 5, 5, (index, node) -> section);
        storage.repositionCenter(center);
        when(area.getSections()).thenReturn(storage);
        when(section.getSectionNode()).thenReturn(center.asLong());
        when(section.getSectionMesh()).thenReturn(CompiledSectionMesh.UNCOMPILED);
        when(updates.getDirtyState(center.asLong())).thenReturn(state);
    }

    @Test
    public void lastSlotOfTheRotatingViewIsPreparedBeforeCrossing() {
        when(updates.hasAllNeighbors(game.level, center.asLong())).thenReturn(true);
        try (var regions = mockConstruction(RenderRegionCache.class)) {
            StreamedArrivalTerrain.rebuild(game.level, game.levelRenderer.viewArea(), updates);
            verify(regions.constructed().getFirst()).createRegion(game.level, center.asLong());
            verify(section).compileAsync(any());
            verify(state).setNotDirty();
        }
    }

    @Test
    public void aMissingCenterChunkIsNotCompiledFromItsEightLoadedNeighbours() {
        when(chunks.getChunk(center.x(), center.z(), FULL, false)).thenReturn(null);
        when(updates.hasAllNeighbors(game.level, center.asLong())).thenReturn(true);
        try (var regions = mockConstruction(RenderRegionCache.class)) {
            StreamedArrivalTerrain.rebuild(game.level, game.levelRenderer.viewArea(), updates);
            verify(section, never()).compileAsync(any());
            verify(state, never()).setNotDirty();
        }
    }

    @Test
    public void airBecomesVisibleWithoutAWorkerTaskAndAPlacedBlockRebuildsIt() {
        var dispatcher = mock(SectionRenderDispatcher.class);
        var storage = new RotatingSectionStorage<RenderSection>(0, 5, 5, (index, node) -> new OfflineSection(dispatcher, index, node));
        storage.repositionCenter(center);
        RenderSection actual = storage.getValue(center.asLong());
        when(game.levelRenderer.viewArea().getSections()).thenReturn(storage);
        when(blocks.hasOnlyAir()).thenReturn(true);
        when(updates.hasAllNeighbors(game.level, center.asLong())).thenReturn(true);
        try (var regions = mockConstruction(RenderRegionCache.class)) {
            StreamedArrivalTerrain.rebuild(game.level, game.levelRenderer.viewArea(), updates);
            assertSame(CompiledSectionMesh.EMPTY, actual.getSectionMesh());
            assertFalse(actual.hasCompileTaskScheduled());
            assertTrue(regions.constructed().isEmpty());
            verify(updates, never()).hasAllNeighbors(eq(game.level), anyLong());
            when(blocks.hasOnlyAir()).thenReturn(false);
            when(state.isDirty()).thenReturn(true);
            StreamedArrivalTerrain.rebuild(game.level, game.levelRenderer.viewArea(), updates);
            assertTrue(actual.hasCompileTaskScheduled());
        }
    }

    @Test
    public void clearingTheLastBlockStillReplacesTheOldMesh() {
        when(section.getSectionMesh()).thenReturn(mock(CompiledSectionMesh.class));
        when(blocks.hasOnlyAir()).thenReturn(true);
        when(state.isDirty()).thenReturn(true);
        when(updates.hasAllNeighbors(game.level, center.asLong())).thenReturn(true);
        try (var regions = mockConstruction(RenderRegionCache.class)) {
            StreamedArrivalTerrain.rebuild(game.level, game.levelRenderer.viewArea(), updates);
            verify(section).compileAsync(any());
            verify(state).setNotDirty();
        }
    }

    @Test
    public void theEyeSectionGetsTheFirstTaskAndLightingIsCheckedOncePerColumn() {
        var dispatcher = mock(SectionRenderDispatcher.class);
        var storage = new RotatingSectionStorage<RenderSection>(1, 4, 6, (index, node) -> new OfflineSection(dispatcher, index, node));
        storage.repositionCenter(center);
        when(game.levelRenderer.viewArea().getSections()).thenReturn(storage);
        when(column.getSections()).thenReturn(new LevelChunkSection[] {blocks, blocks, blocks});
        SectionPos west = SectionPos.of(center.x() - 1, center.y(), center.z());
        when(chunks.getChunk(west.x(), west.z(), FULL, false)).thenReturn(column);
        when(game.level.getMinSectionY()).thenReturn(4);
        for (int y = 4; y <= 6; y++) {
            for (var point : new SectionPos[] {west, center}) {
                long key = SectionPos.asLong(point.x(), y, point.z());
                when(updates.getDirtyState(key)).thenReturn(state);
                when(updates.hasAllNeighbors(game.level, key)).thenReturn(true);
            }
        }
        try (var regions = mockConstruction(RenderRegionCache.class)) {
            StreamedArrivalTerrain.rebuild(game.level, game.levelRenderer.viewArea(), updates);
            var cache = regions.constructed().getFirst();
            var order = inOrder(cache);
            order.verify(cache).createRegion(game.level, center.asLong());
            order.verify(cache).createRegion(game.level, west.asLong());
            verify(updates, times(2)).hasAllNeighbors(eq(game.level), anyLong());
        }
    }

    @Test
    public void aPendingTaskKeepsEditsDirtyUntilTheWorkerFinishes() {
        when(section.hasCompileTaskScheduled()).thenReturn(true);
        when(blocks.hasOnlyAir()).thenReturn(true);
        when(state.isDirty()).thenReturn(true);
        StreamedArrivalTerrain.rebuild(game.level, game.levelRenderer.viewArea(), updates);
        assertTrue(StreamedArrivalTerrain.recover(game, 4));
        verify(section, never()).compileAsync(any());
        verify(state, never()).setNotDirty();
        verify(updates, never()).hasAllNeighbors(eq(game.level), anyLong());
    }

    @Test
    public void aReloadBetweenFramesRebuildsImmediatelyAndUploadsStillRunOnEveryFrame() {
        var renderer = game.levelRenderer;
        var replacement = mock(ViewArea.class);
        var grid = renderer.viewArea().getSections();
        when(replacement.getSections()).thenReturn(grid);
        var dispatcher = mock(SectionRenderDispatcher.class);
        when(renderer.sectionRenderDispatcher()).thenReturn(dispatcher);
        var next = mock(SectionUpdateTracker.class);
        var terrain = new StreamedArrivalTerrain();
        var eye = game.player.getEyePosition();
        try (var singleton = mockStatic(Minecraft.class)) {
            singleton.when(Minecraft::getInstance).thenReturn(game);
            terrain.prepare(game.level, renderer, updates, eye);
            terrain.prepare(game.level, renderer, updates, eye);
            verify(updates).repositionCamera(center);
            when(renderer.viewArea()).thenReturn(replacement);
            terrain.prepare(game.level, renderer, updates, eye);
            verify(updates, times(2)).repositionCamera(center);
            terrain.prepare(game.level, renderer, next, eye);
            verify(next).repositionCamera(center);
            terrain.prepare(game.level, renderer, null, eye);
            terrain.prepare(game.level, renderer, next, eye);
            verify(next, times(2)).repositionCamera(center);
            verify(dispatcher, times(5)).uploadTerrainBuffersToGpu();
            verify(dispatcher, times(5)).unlock();
        }
    }

    @Test
    public void recoveryWaitsForTheCenterThenPublishesAirEvenWithoutNeighbourLighting() {
        var dispatcher = mock(SectionRenderDispatcher.class);
        var grid = new RotatingSectionStorage<RenderSection>(0, 5, 5, (index, node) -> new OfflineSection(dispatcher, index, node));
        grid.repositionCenter(center);
        when(game.levelRenderer.viewArea().getSections()).thenReturn(grid);
        when(chunks.getChunk(center.x(), center.z(), FULL, false)).thenReturn(null, column);
        when(blocks.hasOnlyAir()).thenReturn(true);
        assertTrue(StreamedArrivalTerrain.recover(game, 40));
        assertSame(CompiledSectionMesh.UNCOMPILED, grid.getValue(center.asLong()).getSectionMesh());
        assertFalse(StreamedArrivalTerrain.recover(game, 36));
        assertSame(CompiledSectionMesh.EMPTY, grid.getValue(center.asLong()).getSectionMesh());
        verify(updates, never()).hasAllNeighbors(eq(game.level), anyLong());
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
            verify(state).setDirty(false);
        }
    }
}
