package art.arcane.wormholes.modded.client.render.sodium;

import art.arcane.wormholes.modded.MinecraftTestBase;
import net.caffeinemc.mods.sodium.client.render.chunk.ChunkUpdateTypes;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSection;
import net.caffeinemc.mods.sodium.client.render.chunk.lists.DeferredTaskList;
import net.caffeinemc.mods.sodium.client.render.chunk.lists.TaskCollectingTree;
import net.caffeinemc.mods.sodium.client.render.chunk.occlusion.CullType;
import net.caffeinemc.mods.sodium.client.render.chunk.storage.QueuedSectionStorage;
import net.caffeinemc.mods.sodium.client.render.chunk.tree.RemovableMultiForest;
import net.caffeinemc.mods.sodium.client.render.viewport.Viewport;
import net.caffeinemc.mods.sodium.client.render.viewport.frustum.Frustum;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.SectionPos;
import org.joml.FrustumIntersection;
import org.joml.Vector3d;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

public class SodiumTaskSweepTest extends MinecraftTestBase {
    private static final float DISTANCE = 128.0F;

    @Test
    public void previouslyEmptyDirtySectionsAreQueuedEvenWhenAbsentFromRenderableTerrain() {
        Terrain terrain = new Terrain();
        RenderSection dirty = section(1, ChunkUpdateTypes.REBUILD, false);
        terrain.add(dirty);
        List<Long> rendered = new ArrayList<>();
        SodiumTerrainTraversal.arrival(terrain.renderable, (x, y, z) -> rendered.add(SectionPos.asLong(x, y, z)), viewport(8.0D), DISTANCE);
        assertTrue(rendered.isEmpty());
        SodiumTaskSweep.Work work = terrain.sweep(8.0D);
        assertFalse(work.complete());
        assertEquals(1, work.pending().size());
        assertEquals(SectionPos.asLong(1, 4, 0), work.pending().dequeueNextSectionPos());
        assertEquals(ChunkUpdateTypes.REBUILD, dirty.getPendingUpdate());
    }

    @Test
    public void submittedDirtyBuildsRemainUnreadyUntilUploaded() {
        Terrain terrain = new Terrain();
        RenderSection dirty = section(0, 0, false);
        SodiumArrivalSection arrival = (SodiumArrivalSection) dirty;
        when(arrival.wormholes$buildsPending()).thenReturn(true);
        terrain.add(dirty);
        SodiumTaskSweep.Work submitted = terrain.sweep(8.0D);
        assertTrue(submitted.pending().isEmpty());
        assertFalse(submitted.complete());
        when(arrival.wormholes$terrainComplete()).thenReturn(true);
        when(arrival.wormholes$buildsPending()).thenReturn(false);
        assertTrue(terrain.sweep(8.0D).complete());
    }

    @Test
    public void readinessUsesTheExactWorldAndViewportInsteadOfAnotherResidentPreparation() {
        Terrain first = new Terrain();
        first.add(section(0, 0, true));
        first.add(section(80, ChunkUpdateTypes.INITIAL_BUILD, false));
        Terrain second = new Terrain();
        second.add(section(0, ChunkUpdateTypes.REBUILD, false));
        assertTrue(first.sweep(8.0D).complete());
        assertFalse(first.sweep(1288.0D).complete());
        assertFalse(second.sweep(8.0D).complete());
    }

    @Test
    public void queuedReplacementsAreReadInsteadOfStaleSectionsDuringSafeReadPhases() {
        Terrain terrain = new Terrain();
        RenderSection previous = section(0, 0, true);
        terrain.add(previous);
        terrain.storage.startSafeReadPhase();
        RenderSection replacement = section(0, ChunkUpdateTypes.INITIAL_BUILD, false);
        terrain.add(replacement);
        assertEquals(previous, terrain.storage.getCurrent(0, 4, 0));
        assertFalse(terrain.sweep(8.0D).complete());
        terrain.forest.remove(0, 4, 0);
        terrain.storage.queueRemove(SectionPos.asLong(0, 4, 0));
        assertTrue(terrain.sweep(8.0D).complete());
        terrain.storage.endSafeReadPhase();
    }

    @Test
    public void distanceSelectionRetainsIntersectingSectionsAndExcludesFarTasks() {
        Terrain terrain = new Terrain();
        terrain.add(section(8, ChunkUpdateTypes.REBUILD, false));
        terrain.add(section(9, ChunkUpdateTypes.REBUILD, false));
        SodiumTaskSweep.Work work = terrain.sweep(8.0D);
        assertFalse(work.complete());
        assertEquals(1, work.pending().size());
        assertEquals(SectionPos.asLong(8, 4, 0), work.pending().dequeueNextSectionPos());
    }

    @Test
    public void distanceSelectionPreservesFractionalNegativeCameraCoordinates() {
        Terrain terrain = new Terrain();
        terrain.add(section(-9, ChunkUpdateTypes.REBUILD, false));
        terrain.add(section(-10, ChunkUpdateTypes.REBUILD, false));
        SodiumTaskSweep.Work work = terrain.sweep(-0.25D);
        assertFalse(work.complete());
        assertEquals(1, work.pending().size());
        assertEquals(SectionPos.asLong(-9, 4, 0), work.pending().dequeueNextSectionPos());
    }

    @Test
    public void farSectionsCannotWrapIntoNearbyPackedTaskPositions() {
        Terrain terrain = new Terrain();
        terrain.add(section(0, 0, true));
        terrain.add(section(1024, ChunkUpdateTypes.INITIAL_BUILD, false));
        SodiumTaskSweep.Work work = terrain.sweep(8.0D);
        assertTrue(work.complete());
        assertTrue(work.pending().isEmpty());
    }

    @Test
    public void readinessWaitsForNearbyRunningJobsWithoutWaitingForFarJobs() {
        Terrain terrain = new Terrain();
        RenderSection far = section(80, 0, false);
        when(((SodiumArrivalSection) far).wormholes$buildsPending()).thenReturn(true);
        terrain.add(far);
        assertTrue(terrain.sweep(8.0D).complete());
        RenderSection near = section(0, 0, false);
        when(((SodiumArrivalSection) near).wormholes$buildsPending()).thenReturn(true);
        terrain.add(near);
        SodiumTaskSweep.Work work = terrain.sweep(8.0D);
        assertFalse(work.complete());
        assertTrue(work.pending().isEmpty());
    }

    @Test
    public void resweepingDoesNotRequeueSubmittedOrCompletedSections() {
        Terrain terrain = new Terrain();
        RenderSection section = section(0, ChunkUpdateTypes.INITIAL_BUILD, false);
        terrain.add(section);
        DeferredTaskList initial = terrain.sweep(8.0D).pending();
        assertEquals(1, initial.size());
        when(section.getPendingUpdate()).thenReturn(0);
        assertTrue(terrain.sweep(8.0D).pending().isEmpty());
        when(((SodiumArrivalSection) section).wormholes$terrainComplete()).thenReturn(true);
        assertTrue(terrain.sweep(8.0D).complete());
        when(section.getPendingUpdate()).thenReturn(ChunkUpdateTypes.REBUILD);
        when(((SodiumArrivalSection) section).wormholes$terrainComplete()).thenReturn(false);
        assertEquals(1, terrain.sweep(8.0D).pending().size());
    }

    @Test
    public void sectionsTheArrivingCameraFacesAreQueuedBeforeNearerOnesBehindIt() {
        Terrain terrain = new Terrain();
        terrain.add(section(-1, ChunkUpdateTypes.INITIAL_BUILD, false));
        terrain.add(section(5, ChunkUpdateTypes.INITIAL_BUILD, false));

        DeferredTaskList facingEast = SodiumTaskSweep.collect(terrain.sections, viewport(8.0D), DISTANCE, facing(8.0D, true)).pending();
        DeferredTaskList facingWest = SodiumTaskSweep.collect(terrain.sections, viewport(8.0D), DISTANCE, facing(8.0D, false)).pending();

        assertEquals(SectionPos.asLong(5, 4, 0), facingEast.dequeueNextSectionPos());
        assertEquals(SectionPos.asLong(-1, 4, 0), facingWest.dequeueNextSectionPos());
    }

    @Test
    public void incompleteUploadDoesNotStopCollectionOfOtherDirtySections() {
        Terrain terrain = new Terrain();
        terrain.add(section(0, 0, false));
        terrain.add(section(1, ChunkUpdateTypes.INITIAL_BUILD, false));
        terrain.add(section(2, ChunkUpdateTypes.REBUILD, false));
        SodiumTaskSweep.Work work = terrain.sweep(8.0D);
        assertFalse(work.complete());
        assertEquals(2, work.pending().size());
        work.pending().dequeueNextSectionPos();
        work.pending().dequeueNextSectionPos();
        assertFalse(work.complete());
    }

    @Test
    public void queueMatchesSodiumForMixedVisibleHiddenAndUnbuiltSections() {
        Terrain terrain = new Terrain();
        Viewport view = viewport(8.0D);
        Viewport east = facing(8.0D, true);
        TaskCollectingTree reference = new TaskCollectingTree(view, DISTANCE, 1, CullType.WIDE, terrain.sections.wormholes$level());
        for (int x = -7; x <= 7; x++) {
            RenderSection section = section(x, x % 2 == 0 ? ChunkUpdateTypes.REBUILD : ChunkUpdateTypes.INITIAL_BUILD, false);
            when(section.isInvisible()).thenReturn(x % 3 == 0);
            terrain.add(section);
            reference.visit(section, east.isBoxVisible(section.getCenterX(), section.getCenterY(), section.getCenterZ()));
        }
        DeferredTaskList expected = reference.getPendingTaskLists();
        DeferredTaskList actual = SodiumTaskSweep.collect(terrain.sections, view, DISTANCE, east).pending();
        assertEquals(15, actual.size());
        while (!expected.isEmpty()) {
            assertEquals(expected.dequeueNextSectionPos(), actual.dequeueNextSectionPos());
        }
        assertTrue(actual.isEmpty());
    }

    private static Viewport viewport(double x) {
        return new Viewport(PortalClipFrustum.OPEN, new Vector3d(x, 72.0D, 8.0D));
    }

    private static Viewport facing(double x, boolean east) {
        return new Viewport(new Frustum() {
            @Override
            public boolean testAab(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
                return east ? maxX > 0.0F : minX < 0.0F;
            }

            @Override
            public int intersectAab(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
                return testAab(minX, minY, minZ, maxX, maxY, maxZ) ? FrustumIntersection.INTERSECT : FrustumIntersection.OUTSIDE;
            }

            @Override
            public boolean testSection(float centerX, float centerY, float centerZ) {
                return east == centerX > 0.0F;
            }

            @Override
            public boolean testSectionExpanded(float centerX, float centerY, float centerZ, float extend) {
                return testSection(centerX, centerY, centerZ);
            }
        }, new Vector3d(x, 72.0D, 8.0D));
    }

    private static RenderSection section(int x, int pending, boolean complete) {
        RenderSection section = mock(RenderSection.class, withSettings().extraInterfaces(SodiumArrivalSection.class));
        when(section.getChunkX()).thenReturn(x);
        when(section.getChunkY()).thenReturn(4);
        when(section.getChunkZ()).thenReturn(0);
        when(section.getCenterX()).thenReturn(x * 16 + 8);
        when(section.getCenterY()).thenReturn(72);
        when(section.getCenterZ()).thenReturn(8);
        when(section.getPendingUpdate()).thenReturn(pending);
        when(((SodiumArrivalSection) section).wormholes$terrainComplete()).thenReturn(complete);
        return section;
    }

    private static final class Terrain {
        private final SodiumPortalSections sections = mock(SodiumPortalSections.class);
        private final QueuedSectionStorage storage = new QueuedSectionStorage();
        private final RemovableMultiForest forest = new RemovableMultiForest(DISTANCE);
        private final RemovableMultiForest renderable = new RemovableMultiForest(DISTANCE);

        private final ClientChunkCache chunks = mock(ClientChunkCache.class);

        private Terrain() {
            ClientLevel level = mock(ClientLevel.class);
            when(level.getHeight()).thenReturn(384);
            when(level.getChunkSource()).thenReturn(chunks);
            when(level.getSectionIndexFromSectionY(4)).thenReturn(4);
            when(sections.wormholes$level()).thenReturn(level);
            when(sections.wormholes$storage()).thenReturn(storage);
            when(sections.wormholes$arrivalSections()).thenReturn(forest);
            when(sections.wormholes$renderable()).thenReturn(renderable);
        }

        private SodiumTaskSweep.Work sweep(double x) {
            Viewport view = viewport(x);
            return SodiumTaskSweep.collect(sections, view, DISTANCE, view);
        }

        private void add(RenderSection section) {
            storage.queuePut(SectionPos.asLong(section.getChunkX(), section.getChunkY(), section.getChunkZ()), section);
            forest.add(section);
        }
    }
}
