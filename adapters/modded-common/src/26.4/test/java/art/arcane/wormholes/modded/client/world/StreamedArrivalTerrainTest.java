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
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.phys.Vec3;
import org.junit.Before;
import org.junit.Test;

import static net.minecraft.world.level.chunk.status.ChunkStatus.FULL;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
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
    private final StreamedArrivalTerrain terrain = new StreamedArrivalTerrain();
    private final Minecraft game = mock(Minecraft.class);
    private final ClientChunkCache chunks = mock(ClientChunkCache.class);
    private final LevelLightEngine light = mock(LevelLightEngine.class);
    private final LevelChunk column = mock(LevelChunk.class);
    private final LevelChunkSection blocks = mock(LevelChunkSection.class);
    private final RenderSection section = mock(RenderSection.class);
    private final SectionUpdateTracker updates = mock(SectionUpdateTracker.class, withSettings().extraInterfaces(ArrivalTerrainUpdates.class));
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
        when(game.level.getLightEngine()).thenReturn(light);
        when(light.lightOnInColumn(anyLong())).thenReturn(true);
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
            terrain.rebuild(game.level, game.levelRenderer.viewArea(), updates, Integer.MAX_VALUE);
            verify(regions.constructed().getFirst()).createRegion(game.level, center.asLong());
            verify(section).compileAsync(any());
            verify(state).setNotDirty();
        }
    }

    @Test
    public void aDarkCenterDoesNotBecomeCleanWhenOnlyTheSurroundingChunksAreLit() {
        when(light.lightOnInColumn(SectionPos.getZeroNode(center.asLong()))).thenReturn(false, true);
        when(updates.hasAllNeighbors(game.level, center.asLong())).thenReturn(true);
        try (var regions = mockConstruction(RenderRegionCache.class)) {
            terrain.rebuild(game.level, game.levelRenderer.viewArea(), updates, Integer.MAX_VALUE);
            verify(section, never()).compileAsync(any());
            verify(state, never()).setNotDirty();
            terrain.rebuild(game.level, game.levelRenderer.viewArea(), updates, Integer.MAX_VALUE);
            verify(section).compileAsync(any());
            verify(state).setNotDirty();
        }
    }

    @Test
    public void anEditInTheSameTickInvalidatesACompletedColumn() {
        var renderer = game.levelRenderer;
        var dispatcher = mock(SectionRenderDispatcher.class);
        when(renderer.sectionRenderDispatcher()).thenReturn(dispatcher);
        when(section.getSectionMesh()).thenReturn(CompiledSectionMesh.EMPTY);
        when(updates.hasAllNeighbors(game.level, center.asLong())).thenReturn(true);
        try (var singleton = mockStatic(Minecraft.class); var regions = mockConstruction(RenderRegionCache.class)) {
            singleton.when(Minecraft::getInstance).thenReturn(game);
            terrain.prepare(game.level, renderer, updates, game.player.getEyePosition());
            verify(section, never()).compileAsync(any());
            when(state.isDirty()).thenReturn(true);
            when(((ArrivalTerrainUpdates) updates).wormholes$terrainRevision()).thenReturn(1L);
            terrain.prepare(game.level, renderer, updates, game.player.getEyePosition());
            verify(section).compileAsync(any());
        }
    }

    @Test
    public void aLocalEditRevisitsTheChangedColumnWithoutWalkingSettledNeighbors() {
        var dispatcher = mock(SectionRenderDispatcher.class);
        var grid = new RotatingSectionStorage<RenderSection>(2, 5, 5, (index, node) -> new OfflineSection(dispatcher, index, node));
        grid.repositionCenter(center);
        var area = game.levelRenderer.viewArea();
        when(area.getSections()).thenReturn(grid);
        when(blocks.hasOnlyAir()).thenReturn(true);
        var tracker = (ArrivalTerrainUpdates) updates;
        for (int x = center.x() - 2; x <= center.x() + 2; x++) {
            for (int z = center.z() - 2; z <= center.z() + 2; z++) {
                when(chunks.getChunk(x, z, FULL, false)).thenReturn(column);
                when(updates.getDirtyState(SectionPos.asLong(x, center.y(), z))).thenReturn(state);
                when(tracker.wormholes$columnUnchanged(x, z, 0L)).thenReturn(x != center.x() || z != center.z());
            }
        }
        terrain.rebuild(game.level, area, updates, Integer.MAX_VALUE);
        verify(chunks, times(25)).getChunk(anyInt(), anyInt(), eq(FULL), eq(false));
        when(tracker.wormholes$terrainRevision()).thenReturn(1L);
        when(state.isDirty()).thenReturn(true);
        when(blocks.hasOnlyAir()).thenReturn(false);
        when(updates.hasAllNeighbors(game.level, center.asLong())).thenReturn(true);
        try (var regions = mockConstruction(RenderRegionCache.class)) {
            terrain.rebuild(game.level, area, updates, Integer.MAX_VALUE);
            assertTrue(grid.getValue(center.asLong()).hasCompileTaskScheduled());
            verify(chunks, times(26)).getChunk(anyInt(), anyInt(), eq(FULL), eq(false));
            verify(regions.constructed().getFirst()).createRegion(game.level, center.asLong());
        }
    }

    @Test
    public void aMissingCenterChunkIsNotCompiledFromItsEightLoadedNeighbours() {
        when(chunks.getChunk(center.x(), center.z(), FULL, false)).thenReturn(null);
        when(updates.hasAllNeighbors(game.level, center.asLong())).thenReturn(true);
        try (var regions = mockConstruction(RenderRegionCache.class)) {
            terrain.rebuild(game.level, game.levelRenderer.viewArea(), updates, Integer.MAX_VALUE);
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
            terrain.rebuild(game.level, game.levelRenderer.viewArea(), updates, Integer.MAX_VALUE);
            assertSame(CompiledSectionMesh.EMPTY, actual.getSectionMesh());
            assertFalse(actual.hasCompileTaskScheduled());
            assertTrue(regions.constructed().isEmpty());
            verify(updates, never()).hasAllNeighbors(eq(game.level), anyLong());
            terrain.rebuild(game.level, game.levelRenderer.viewArea(), updates, Integer.MAX_VALUE);
            verify(chunks).getChunk(center.x(), center.z(), FULL, false);
            when(((ArrivalTerrainUpdates) updates).wormholes$terrainRevision()).thenReturn(1L);
            when(blocks.hasOnlyAir()).thenReturn(false);
            when(state.isDirty()).thenReturn(true);
            terrain.rebuild(game.level, game.levelRenderer.viewArea(), updates, Integer.MAX_VALUE);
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
            terrain.rebuild(game.level, game.levelRenderer.viewArea(), updates, Integer.MAX_VALUE);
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
            terrain.rebuild(game.level, game.levelRenderer.viewArea(), updates, Integer.MAX_VALUE);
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
        terrain.rebuild(game.level, game.levelRenderer.viewArea(), updates, Integer.MAX_VALUE);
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
    public void everyViewRadiusStartsAtTheEyeAndVisitsEveryColumnExactlyOnce() {
        for (int radius = 0; radius <= 32; radius++) {
            long[] order = StreamedArrivalTerrain.columns(radius);
            int width = radius * 2 + 1;
            assertEquals(width * width, order.length);
            assertEquals(ChunkPos.pack(0, 0), order[0]);
            boolean[] seen = new boolean[order.length];
            for (int index = 0; index < order.length; index++) {
                int x = ChunkPos.getX(order[index]);
                int z = ChunkPos.getZ(order[index]);
                int distance = Math.max(Math.abs(x), Math.abs(z));
                assertTrue(distance <= radius);
                assertEquals(index < 9, distance <= 1);
                int slot = (x + radius) * width + z + radius;
                assertFalse(seen[slot]);
                seen[slot] = true;
            }
        }
    }

    @Test
    public void movingToAnotherExitWhileTheQueueIsFullStartsAtTheNewEyeAndDropsOldCopies() {
        var dispatcher = mock(SectionRenderDispatcher.class);
        var area = game.levelRenderer.viewArea();
        var grid = new RotatingSectionStorage<RenderSection>(2, 5, 5, (index, node) -> new OfflineSection(dispatcher, index, node));
        when(area.getSections()).thenReturn(grid);
        when(updates.hasAllNeighbors(eq(game.level), anyLong())).thenReturn(true);
        var far = SectionPos.of(-512, center.y(), 250);
        when(chunks.getChunk(far.x(), far.z(), FULL, false)).thenReturn(column);
        when(updates.getDirtyState(far.asLong())).thenReturn(state);
        try (var regions = mockConstruction(RenderRegionCache.class)) {
            grid.repositionCenter(center);
            assertTrue(terrain.rebuild(game.level, area, updates, -100));
            verify(regions.constructed().getFirst()).createRegion(game.level, center.asLong());
            grid.repositionCenter(far);
            assertTrue(terrain.rebuild(game.level, area, updates, -100));
            assertEquals(2, regions.constructed().size());
            verify(regions.constructed().getLast()).createRegion(game.level, far.asLong());
            terrain.endTick();
            grid.getValue(far.asLong()).reset();
            assertTrue(terrain.rebuild(game.level, area, updates, 0));
            assertEquals(3, regions.constructed().size());
        }
    }

    @Test
    public void aBusyQueueKeepsTheLandingReadyAndRefillsWhenWorkersDrainIt() {
        var dispatcher = mock(SectionRenderDispatcher.class);
        when(game.levelRenderer.sectionRenderDispatcher()).thenReturn(dispatcher);
        var grid = new RotatingSectionStorage<RenderSection>(2, 5, 5, (index, node) -> new OfflineSection(dispatcher, index, node));
        grid.repositionCenter(center);
        when(game.levelRenderer.viewArea().getSections()).thenReturn(grid);
        when(dispatcher.getCompileQueueSize()).thenReturn(9, 9, 0, 0);
        for (int x = center.x() - 2; x <= center.x() + 2; x++) {
            for (int z = center.z() - 2; z <= center.z() + 2; z++) {
                when(chunks.getChunk(x, z, FULL, false)).thenReturn(column);
                long key = SectionPos.asLong(x, center.y(), z);
                when(updates.getDirtyState(key)).thenReturn(state);
                when(updates.hasAllNeighbors(game.level, key)).thenReturn(true);
            }
        }
        try (var singleton = mockStatic(Minecraft.class); var regions = mockConstruction(RenderRegionCache.class)) {
            singleton.when(Minecraft::getInstance).thenReturn(game);
            for (int expected : new int[] {9, 9, 18, 25}) {
                terrain.prepare(game.level, game.levelRenderer, updates, game.player.getEyePosition());
                int[] submitted = {0};
                grid.forEach(slot -> {
                    if (slot.hasCompileTaskScheduled()) submitted[0]++;
                    int dx = Math.abs(SectionPos.x(slot.getSectionNode()) - center.x());
                    int dz = Math.abs(SectionPos.z(slot.getSectionNode()) - center.z());
                    if (Math.max(dx, dz) <= 1) assertTrue(slot.hasCompileTaskScheduled());
                });
                assertEquals(expected, submitted[0]);
            }
            verify(dispatcher, times(4)).uploadTerrainBuffersToGpu();
            verify(state, times(25)).setNotDirty();
            assertEquals("same-tick refills reuse the same section copies", 1, regions.constructed().size());
        }
    }

    @Test
    public void aPartialColumnKeepsRetryingPendingWorkWithoutAnEdit() {
        when(chunks.getChunk(center.x(), center.z(), FULL, false)).thenReturn(null, column);
        when(updates.hasAllNeighbors(game.level, center.asLong())).thenReturn(false, true);
        try (var regions = mockConstruction(RenderRegionCache.class)) {
            var area = game.levelRenderer.viewArea();
            terrain.rebuild(game.level, area, updates, Integer.MAX_VALUE);
            terrain.rebuild(game.level, area, updates, Integer.MAX_VALUE);
            verify(section, never()).compileAsync(any());
            terrain.rebuild(game.level, area, updates, Integer.MAX_VALUE);
            verify(section).compileAsync(any());
            // A cancelled worker can leave the mesh uncompiled and the tracker clean.
            terrain.rebuild(game.level, area, updates, Integer.MAX_VALUE);
            verify(section, times(2)).compileAsync(any());
            when(section.getSectionMesh()).thenReturn(CompiledSectionMesh.EMPTY);
            terrain.rebuild(game.level, area, updates, Integer.MAX_VALUE);
            terrain.rebuild(game.level, area, updates, Integer.MAX_VALUE);
            verify(chunks, times(5)).getChunk(center.x(), center.z(), FULL, false);
        }
    }

    @Test
    public void rotatingAboveTheBuildCeilingDoesNotReuseAnotherColumnsReadyBit() {
        var dispatcher = mock(SectionRenderDispatcher.class);
        var grid = new RotatingSectionStorage<RenderSection>(0, -4, -4, (index, node) -> new OfflineSection(dispatcher, index, node));
        var area = game.levelRenderer.viewArea();
        when(area.getSections()).thenReturn(grid);
        when(game.level.getMinSectionY()).thenReturn(-4);
        when(blocks.hasOnlyAir()).thenReturn(true);
        for (int x : new int[] {-1, -2, -1}) {
            long key = SectionPos.asLong(x, -4, -37);
            grid.repositionCenter(SectionPos.of(x, 40, -37));
            when(chunks.getChunk(x, -37, FULL, false)).thenReturn(column);
            when(updates.getDirtyState(key)).thenReturn(state);
            terrain.rebuild(game.level, area, updates, Integer.MAX_VALUE);
            assertSame(CompiledSectionMesh.EMPTY, grid.getValue(key).getSectionMesh());
        }
        verify(state, times(3)).setNotDirty();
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
