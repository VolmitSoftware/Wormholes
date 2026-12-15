package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.wormholes.modded.mixin.client.ClientWorldOcclusionAccess;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.SectionOcclusionGraph;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.ChunkLoadingRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector4d;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

public class ArrivalVisibilityTest extends MinecraftTestBase {
    private final VanillaTerrainBackend terrain = VanillaTerrainBackend.INSTANCE;
    private final LevelRenderer renderer = mock(LevelRenderer.class);
    private final SectionOcclusionGraph graph = mock(SectionOcclusionGraph.class, withSettings().extraInterfaces(ClientWorldOcclusionAccess.class));
    private final ViewArea area = mock(ViewArea.class);
    private final Camera camera = mock(Camera.class);
    private final ObjectArrayList<RenderSection> visible = new ObjectArrayList<>();
    private final ObjectArrayList<RenderSection> nearby = new ObjectArrayList<>();
    private final Frustum frustum = new Frustum(new Matrix4f(), new Matrix4f().perspective(1.2F, 1.6F, 0.05F, 512));
    private Future<?> job;

    @Before
    public void setUp() {
        frustum.prepare(8, 8, 8);
        when(camera.getCullFrustum()).thenReturn(frustum);
        when(camera.position()).thenReturn(new Vec3(8, 8, 8));
        when(renderer.viewArea()).thenReturn(area);
        when(renderer.sectionOcclusionGraph()).thenReturn(graph);
        when(renderer.visibleSections()).thenReturn(visible);
        when(renderer.nearbyVisibleSections()).thenReturn(nearby);
        doAnswer(invocation -> {
            visible.clear();
            nearby.clear();
            return null;
        }).when(renderer).clearVisibleSections();
        when(area.getCameraSectionPos()).thenReturn(SectionPos.of(0, 0, 0));
        when(area.getViewDistance()).thenReturn(6);
        when(((ClientWorldOcclusionAccess) graph).wormholes$fullUpdateTask()).thenAnswer(invocation -> job);
    }

    @After
    public void cleanUp() {
        terrain.clearArrival();
    }

    private RenderSection section(int z, boolean compiled) {
        return section(0, 0, z, compiled);
    }

    private RenderSection section(int x, int y, int z, boolean compiled) {
        RenderSection section = mock(RenderSection.class);
        when(section.getSectionNode()).thenReturn(SectionPos.asLong(x, y, z));
        when(section.getBoundingBox()).thenReturn(new AABB(x * 16, y * 16, z * 16, x * 16 + 16, y * 16 + 16, z * 16 + 16));
        when(section.getSectionMesh()).thenReturn(compiled ? CompiledSectionMesh.EMPTY : CompiledSectionMesh.UNCOMPILED);
        when(area.getRenderSectionAt(new BlockPos(x * 16, y * 16, z * 16))).thenReturn(section);
        return section;
    }

    @Test
    public void roundedDistanceAppliesOnlyToTheArrivingMainView() {
        RenderSection inside = section(4, 0, -6, true);
        RenderSection corner = section(6, 0, -6, true);
        Frustum wide = new Frustum(new Matrix4f(), new Matrix4f().perspective(1.7F, 2.0F, 0.05F, 512));
        wide.prepare(8, 8, 8);
        VanillaTerrainBackend.discover(area, wide, null, camera.position(), visible, nearby);
        assertEquals(List.of(inside), visible);
        visible.clear();
        VanillaTerrainBackend.discover(area, wide, new org.joml.Vector4d(0, 0, -1, 0), camera.position(), visible, nearby);
        assertEquals(List.of(inside, corner), visible);
    }

    @Test
    public void verticalRangeKeepsTheNearestBoundaryAboveBuildHeight() {
        when(area.maxSectionY()).thenReturn(9);
        RenderSection top = section(0, 9, -3, true);
        section(0, 8, -3, true);
        Frustum down = new Frustum(new Matrix4f().rotationX(1.4F), new Matrix4f().perspective(1.5F, 1.6F, 0.05F, 512));
        Vec3 high = new Vec3(8, 300, 8);
        down.prepare(high.x, high.y, high.z);
        VanillaTerrainBackend.discover(area, down, null, high, visible, nearby);
        assertEquals(List.of(top), visible);
    }

    @Test
    public void clippedBandsMatchIndividualSectionsAcrossVerticalViewsAndPartialHeightBands() {
        when(area.getViewDistance()).thenReturn(3);
        when(area.minSectionY()).thenReturn(-5);
        when(area.maxSectionY()).thenReturn(5);
        Vec3 eye = new Vec3(7.25, 2.125, 12.75);
        List<RenderSection> all = new ArrayList<>();
        for (int x = -1; x <= 1; x++) {
            for (int z = -2; z <= 1; z++) {
                for (int y = -5; y <= 5; y++) {
                    all.add(section(x, y, z, true));
                }
            }
        }
        // Keep the positive corner of each box on this side of a tilted portal's plane.
        var plane = new Vector4d(1, -0.75, 0.25, -8);
        for (float pitch : new float[]{-1.56f, -0.4f, 0, 0.8f, 1.56f}) {
            for (boolean mirror : new boolean[]{true, false}) {
                var view = new Matrix4f().rotationXYZ(pitch, -0.37f, 0.43f).scale(mirror ? -1 : 1, 1, 1);
                var clip = new Frustum(view, new Matrix4f().perspective(1.2f, 1.6f, 0.05f, 512));
                clip.prepare(eye.x, eye.y, eye.z);
                List<RenderSection> expected = all.stream().filter(section -> {
                    var box = section.getBoundingBox();
                    return clip.isVisible(box) && box.maxX - 0.75 * box.minY + 0.25 * box.maxZ >= 8;
                }).sorted(Comparator.comparingDouble(section -> section.getBoundingBox().getCenter().distanceToSqr(eye))).toList();
                assertTrue(!expected.isEmpty() && expected.size() < all.size());
                visible.clear();
                nearby.clear();
                VanillaTerrainBackend.discover(area, clip, plane, eye, visible, nearby);
                assertEquals(expected, visible);
                assertEquals(expected.stream().filter(section -> section.getBoundingBox().distanceToSqr(eye) <= 32 * 32).toList(), nearby);
            }
        }
    }

    @Test
    public void aCustomFrustumCanRejectAnIndividualSectionWithinAnOtherwiseVisibleBand() {
        when(area.minSectionY()).thenReturn(-2);
        when(area.maxSectionY()).thenReturn(1);
        when(area.getViewDistance()).thenReturn(2);
        var accepted = section(0, -1, -1, true);
        var rejected = section(0, 0, -1, true);
        var custom = new Frustum(frustum) {
            @Override
            public boolean isVisible(AABB box) {
                return box != rejected.getBoundingBox();
            }
        };
        VanillaTerrainBackend.discover(area, custom, null, camera.position(), visible, nearby);
        assertEquals(List.of(accepted), visible);
    }

    private void cross() {
        terrain.arrive(renderer, new CameraRenderState(), 70, new ChunkLoadingRenderState());
    }

    @Test
    public void pendingGraphDrawsPreparedSectionsAndOnlyRequestsNearbyColdBuilds() throws Exception {
        RenderSection near = section(0, false);
        RenderSection ready = section(-4, true);
        section(-5, false);
        section(5, true);
        cross();
        job = mock(Future.class);
        terrain.discoverSections(renderer, camera);
        verify(job, never()).get();
        assertEquals(List.of(near, ready), visible);
        assertEquals(List.of(near), nearby);
    }

    @Test
    public void quickReversalRejectsTheOutgoingGraphAndHandsOffOnceEvenAtFixedYaw() {
        RenderSection ready = section(-1, true);
        CompletableFuture<Void> old = new CompletableFuture<>();
        job = old;
        cross();
        old.complete(null);
        terrain.discoverSections(renderer, camera);
        assertEquals(List.of(ready), visible);
        verify(graph, never()).addSectionsInFrustum(any(), any(), any());
        job = CompletableFuture.completedFuture(null);
        terrain.discoverSections(renderer, camera);
        terrain.discoverSections(renderer, camera);
        verify(graph).addSectionsInFrustum(frustum, visible, nearby);
    }

    @Test
    public void continuousCameraMovementDoesNotKeepTheTemporaryViewAlive() {
        cross();
        CompletableFuture<Void> incoming = new CompletableFuture<>();
        job = incoming;
        terrain.discoverSections(renderer, camera);
        incoming.complete(null);
        job = new CompletableFuture<>();
        terrain.discoverSections(renderer, camera);
        verify(graph).addSectionsInFrustum(frustum, visible, nearby);
    }

    private RenderSection drawable(int z) {
        var section = section(z, true);
        var mesh = mock(CompiledSectionMesh.class);
        when(mesh.hasRenderableLayers()).thenReturn(true);
        when(section.getSectionMesh()).thenReturn(mesh);
        return section;
    }

    @Test
    public void completedGraphWithOnlyColdSectionsKeepsPreparedTerrainDuringOneRetry() {
        var pending = section(0, false);
        var ready = drawable(-1);
        var distant = drawable(-4);
        doAnswer(call -> {
            visible.add(pending);
            nearby.add(pending);
            return null;
        }).when(graph).addSectionsInFrustum(any(), any(), any());
        cross();
        job = CompletableFuture.completedFuture(null);
        terrain.discoverSections(renderer, camera);
        assertEquals(List.of(pending, ready, distant), visible);
        assertEquals(List.of(pending, ready), nearby);
        verify(graph, times(2)).invalidate();
        // Re-polling the task that missed the uploads cannot end the recovery.
        terrain.discoverSections(renderer, camera);
        assertEquals(List.of(pending, ready, distant), visible);
        verify(graph).addSectionsInFrustum(any(), any(), any());
        job = CompletableFuture.completedFuture(null);
        terrain.discoverSections(renderer, camera);
        terrain.discoverSections(renderer, camera);
        assertEquals(List.of(pending), visible);
        assertEquals(List.of(pending), nearby);
        verify(graph, times(2)).invalidate();
        verify(graph, times(2)).addSectionsInFrustum(any(), any(), any());
    }

    @Test
    public void aVoidViewAndAnUncompiledColumnDoNotCauseRepeatedDiscovery() {
        var cold = section(-1, false);
        section(-2, true);
        doAnswer(call -> {
            visible.add(cold);
            nearby.add(cold);
            return null;
        }).when(graph).addSectionsInFrustum(any(), any(), any());
        cross();
        job = CompletableFuture.completedFuture(null);
        terrain.discoverSections(renderer, camera);
        terrain.discoverSections(renderer, camera);
        assertEquals(List.of(cold), visible);
        assertEquals(List.of(cold), nearby);
        verify(graph).invalidate();
        verify(graph).addSectionsInFrustum(any(), any(), any());
    }

    @Test
    public void theFirstDrawableGraphTakesOverWithoutAddingOccludedTerrain() {
        var visibleSection = drawable(-1);
        drawable(-2);
        doAnswer(call -> {
            visible.add(visibleSection);
            nearby.add(visibleSection);
            return null;
        }).when(graph).addSectionsInFrustum(any(), any(), any());
        cross();
        job = CompletableFuture.completedFuture(null);
        terrain.discoverSections(renderer, camera);
        terrain.discoverSections(renderer, camera);
        assertEquals(List.of(visibleSection), visible);
        assertEquals(List.of(visibleSection), nearby);
        verify(graph).invalidate();
        verify(graph).addSectionsInFrustum(any(), any(), any());
        verify(area, never()).getCameraSectionPos();
    }

    @Test
    public void aReversalDuringTheEmptyGraphRetryCannotInstallTheOldJob() {
        var prepared = drawable(-1);
        cross();
        job = CompletableFuture.completedFuture(null);
        terrain.discoverSections(renderer, camera);
        assertEquals(List.of(prepared), visible);
        var retry = new CompletableFuture<Void>();
        job = retry;
        terrain.discoverSections(renderer, camera);
        cross();
        retry.complete(null);
        terrain.discoverSections(renderer, camera);
        assertEquals(List.of(prepared), visible);
        verify(graph).addSectionsInFrustum(any(), any(), any());
        verify(graph, times(3)).invalidate();
    }

    @Test
    public void vanillaWorkerBeforeTheFirstChunkAnnouncementCannotBlankAnUploadedSection() throws Exception {
        // Use the game's real worker, rotating view area and octree. Only the GPU buffer pool is absent.
        var game = mock(Minecraft.class);
        when(game.isSameThread()).thenReturn(true);
        var dispatcher = mock(SectionRenderDispatcher.class);
        var lock = SectionRenderDispatcher.class.getDeclaredField("copyLock");
        lock.setAccessible(true);
        lock.set(dispatcher, new ReentrantLock());
        var buffers = SectionRenderDispatcher.class.getDeclaredField("chunkUberBuffers");
        buffers.setAccessible(true);
        buffers.set(dispatcher, Map.of());
        var worker = new WorkerGraph();
        try (var access = mockStatic(Minecraft.class)) {
            access.when(Minecraft::getInstance).thenReturn(game);
            var grid = new ViewArea(dispatcher, 0, 15, 0, 0, 3, worker);
            grid.repositionCamera(SectionPos.of(0, 0, 0));
            worker.waitAndReset(grid);
            when(renderer.viewArea()).thenReturn(grid);
            when(renderer.sectionOcclusionGraph()).thenReturn(worker);
            var state = new CameraRenderState();
            state.pos = camera.position();
            state.blockPos = BlockPos.containing(state.pos);
            state.cullFrustum = frustum;
            var loading = new ChunkLoadingRenderState();
            terrain.arrive(renderer, state, 70, loading);
            var first = worker.wormholes$fullUpdateTask();
            first.get(10, TimeUnit.SECONDS);
            assertTrue(worker.expectedChunks().contains(ChunkPos.pack(0, 0)));
            var section = grid.getRenderSectionAt(state.blockPos);
            var mesh = mock(CompiledSectionMesh.class);
            when(mesh.hasRenderableLayers()).thenReturn(true);
            section.sectionMesh.set(mesh);
            worker.addSectionsInFrustum(frustum, visible, nearby);
            assertTrue(visible.isEmpty());
            terrain.discoverSections(renderer, camera);
            assertEquals(List.of(section), visible);
            loading.addedLoadedChunks.add(ChunkPos.pack(0, 0));
            worker.update(state, 70, loading);
            var retry = worker.wormholes$fullUpdateTask();
            assertTrue(first != retry);
            retry.get(10, TimeUnit.SECONDS);
            terrain.discoverSections(renderer, camera);
            assertEquals(List.of(section), visible);
            visible.clear();
            terrain.discoverSections(renderer, camera);
            assertTrue("vanilla owns the list after handoff", visible.isEmpty());
        } finally {
            worker.waitAndReset(null);
        }
    }

    private static final class WorkerGraph extends SectionOcclusionGraph implements ClientWorldOcclusionAccess {
        @Override
        public Future<?> wormholes$fullUpdateTask() {
            try {
                var task = SectionOcclusionGraph.class.getDeclaredField("fullUpdateTask");
                task.setAccessible(true);
                return (Future<?>) task.get(this);
            } catch (ReflectiveOperationException failure) {
                throw new AssertionError(failure);
            }
        }
    }

    @Test
    public void failedDiscoveryRetriesWithoutDroppingTerrain() {
        RenderSection ready = section(-1, true);
        cross();
        job = CompletableFuture.failedFuture(new IllegalStateException());
        terrain.discoverSections(renderer, camera);
        assertEquals(List.of(ready), visible);
        verify(graph, times(2)).invalidate();
        job = CompletableFuture.completedFuture(null);
        terrain.discoverSections(renderer, camera);
        verify(graph).addSectionsInFrustum(frustum, visible, nearby);
    }

    @Test
    public void replacingTheViewAreaDiscardsTheOldHandoff() {
        cross();
        when(renderer.viewArea()).thenReturn(mock(ViewArea.class));
        terrain.discoverSections(renderer, camera);
        when(renderer.viewArea()).thenReturn(area);
        terrain.discoverSections(renderer, camera);
        verify(renderer, never()).clearVisibleSections();
    }

    @Test
    public void aSecondCrossingSupersedesTheFirstFlight() {
        RenderSection ready = section(-1, true);
        cross();
        CompletableFuture<Void> first = new CompletableFuture<>();
        job = first;
        terrain.discoverSections(renderer, camera);
        cross();
        first.complete(null);
        terrain.discoverSections(renderer, camera);
        assertEquals(List.of(ready), visible);
        verify(graph, never()).addSectionsInFrustum(any(), any(), any());
    }
}
