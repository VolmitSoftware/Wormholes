package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.wormholes.modded.mixin.client.ClientWorldOcclusionAccess;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.SectionOcclusionGraph;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.ChunkLoadingRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;

import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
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
