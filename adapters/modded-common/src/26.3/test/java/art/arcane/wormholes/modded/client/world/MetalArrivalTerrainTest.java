package art.arcane.wormholes.modded.client.world;

import art.arcane.wormholes.modded.MinecraftTestBase;
import net.minecraft.client.SectionUpdateTracker;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.RenderRegionCache;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection;
import net.minecraft.core.SectionPos;
import net.minecraft.world.phys.Vec3;
import org.junit.Before;
import org.junit.Test;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

public class MetalArrivalTerrainTest extends MinecraftTestBase {
    private final Vec3 eye = new Vec3(1125.5, 81.6, 101);
    private final SectionPos head = SectionPos.of(eye);
    private final SectionPos floor = SectionPos.of(eye.subtract(0, 2, 0));
    private final ClientLevel level = mock(ClientLevel.class);
    private final LevelRenderer renderer = mock(LevelRenderer.class);
    private final SectionRenderDispatcher dispatcher = mock(SectionRenderDispatcher.class);
    private final ViewArea area = mock(ViewArea.class);
    private final SectionUpdateTracker updates = mock(SectionUpdateTracker.class);

    @Before
    public void setupRenderer() {
        when(renderer.viewArea()).thenReturn(area);
        when(renderer.sectionRenderDispatcher()).thenReturn(dispatcher);
        when(level.hasChunk(head.x(), head.z())).thenReturn(true);
    }

    private RenderSection section(SectionPos pos, boolean lit) {
        RenderSection result = mock(RenderSection.class);
        var state = mock(SectionUpdateTracker.SectionDirtyState.class);
        when(result.getSectionNode()).thenReturn(pos.asLong());
        when(result.getSectionMesh()).thenReturn(CompiledSectionMesh.UNCOMPILED);
        when(area.getRenderSectionAt(pos.origin())).thenReturn(result);
        when(updates.getDirtyState(pos.asLong())).thenReturn(state);
        when(updates.hasAllNeighbors(level, pos.asLong())).thenReturn(lit);
        return result;
    }

    @Test
    public void preparingEveryFrameKeepsTheQueuedBuildAndUploadsCompletedWork() {
        RenderSection room = section(head, true);
        RenderSection dark = section(floor, false);
        MetalArrivalTerrain arrival = new MetalArrivalTerrain();
        try (var regions = mockConstruction(RenderRegionCache.class)) {
            arrival.prepare(level, renderer, updates, eye, 1);
            arrival.prepare(level, renderer, updates, eye, 1);
            arrival.prepare(level, renderer, updates, eye, 2);
            verify(room).compileAsync(any());
            verify(dark, never()).compileAsync(any());
            verify(dispatcher, times(3)).uploadTerrainBuffersToGpu();
            verify(dispatcher, times(3)).unlock();
        }
    }

    @Test
    public void aReloadAtASectionBoundaryRestoresBothTheRoomAndTheFloor() {
        RenderSection room = section(head, true);
        RenderSection ground = section(floor, false);
        try (var regions = mockConstruction(RenderRegionCache.class)) {
            MetalArrivalTerrain.recover(level, renderer, updates, eye);
            verify(room).compileSync(any());
            verify(ground).compileSync(any());
            verify(updates.getDirtyState(head.asLong())).setNotDirty();
            verify(updates.getDirtyState(floor.asLong()), never()).setNotDirty();
            verify(dispatcher).uploadTerrainBuffersToGpu();
        }
    }

    @Test
    public void aReloadKeepsReadyMeshesAndSkipsReassignedSlots() {
        RenderSection room = section(head, true);
        RenderSection ground = section(floor, true);
        when(room.getSectionMesh()).thenReturn(CompiledSectionMesh.EMPTY);
        when(ground.getSectionNode()).thenReturn(head.asLong());
        try (var regions = mockConstruction(RenderRegionCache.class)) {
            MetalArrivalTerrain.recover(level, renderer, updates, eye);
            verify(room, never()).compileSync(any());
            verify(ground, never()).compileSync(any());
        }
    }
}
