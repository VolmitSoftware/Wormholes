package art.arcane.wormholes.modded.seamless;

import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.wormholes.modded.mixin.SeamlessChunkMapAccess;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ThreadedLevelLightEngine;
import net.minecraft.world.level.ChunkPos;
import org.junit.Test;

import java.util.concurrent.CompletableFuture;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class SharedLandingLightTest extends MinecraftTestBase {
    private final ChunkMap chunks = mock(ChunkMap.class, withSettings().extraInterfaces(SeamlessChunkMapAccess.class));
    private final ThreadedLevelLightEngine engine = mock(ThreadedLevelLightEngine.class);
    private final ChunkPos center = new ChunkPos(-3, 6);

    private LightSettle column(int x, int z) {
        ChunkHolder holder = mock(ChunkHolder.class, withSettings().extraInterfaces(LightSettledColumn.class));
        LightSettle state = new LightSettle();
        when(((LightSettledColumn) holder).wormholesLightSettle()).thenReturn(state);
        when(((SeamlessChunkMapAccess) chunks).wormholesVisibleChunk(ChunkPos.pack(x, z))).thenReturn(holder);
        return state;
    }

    @Test
    public void changingADiagonalNeighborBlocksEveryViewerWithOneWaitPerChange() {
        var diagonal = column(-4, 7);
        column(-3, 6);
        var first = new CompletableFuture<Void>();
        var second = new CompletableFuture<Void>();
        doReturn(first, second).when(engine).waitForPendingTasks(-4, 7);
        assertTrue(RemoteRoutes.lightSettled(chunks, engine, center));
        verifyNoInteractions(engine);
        diagonal.changed();
        for (int viewer = 0; viewer < 128; viewer++) {
            assertFalse(RemoteRoutes.lightSettled(chunks, engine, center));
        }
        verify(engine).waitForPendingTasks(-4, 7);
        diagonal.changed();
        first.complete(null);
        assertFalse(RemoteRoutes.lightSettled(chunks, engine, center));
        second.complete(null);
        for (int viewer = 0; viewer < 128; viewer++) {
            assertTrue(RemoteRoutes.lightSettled(chunks, engine, center));
        }
        verify(engine, times(2)).waitForPendingTasks(-4, 7);
        verifyNoMoreInteractions(engine);
    }

    @Test
    public void schedulesEveryChangedNeighborInOneCheckAndIgnoresChangesOutsideTheFootprint() {
        column(-3, 6).changed();
        column(-2, 5).changed();
        column(-1, 6).changed();
        var centerWork = new CompletableFuture<Void>();
        var cornerWork = new CompletableFuture<Void>();
        doReturn(centerWork).when(engine).waitForPendingTasks(-3, 6);
        doReturn(cornerWork).when(engine).waitForPendingTasks(-2, 5);
        assertFalse(RemoteRoutes.lightSettled(chunks, engine, center));
        verify(engine).waitForPendingTasks(-3, 6);
        verify(engine).waitForPendingTasks(-2, 5);
        centerWork.complete(null);
        assertFalse(RemoteRoutes.lightSettled(chunks, engine, center));
        cornerWork.complete(null);
        assertTrue(RemoteRoutes.lightSettled(chunks, engine, center));
        verifyNoMoreInteractions(engine);
    }
}
