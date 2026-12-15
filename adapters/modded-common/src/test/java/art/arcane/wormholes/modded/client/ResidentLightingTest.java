package art.arcane.wormholes.modded.client;

import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.wormholes.modded.mixin.client.ArrivalLevelAccess;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.lighting.LevelLightEngine;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayDeque;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

public class ResidentLightingTest extends MinecraftTestBase {
    private final ClientLevel home = ResidentTestFixtures.level(ResidentTestFixtures.OVERWORLD);
    private final ClientLevel away = mock(ClientLevel.class, withSettings().extraInterfaces(ArrivalLevelAccess.class));
    private final LevelLightEngine light = mock(LevelLightEngine.class);
    private final ArrayDeque<Runnable> queued = new ArrayDeque<>();

    @Before
    public void queue() throws ReflectiveOperationException {
        var chunks = mock(ClientChunkCache.class);
        when(chunks.getLightEngine()).thenReturn(light);
        when(away.getChunkSource()).thenReturn(chunks);
        when(away.getLevelData()).thenReturn(mock(ClientLevel.ClientLevelData.class));
        when(((ArrivalLevelAccess) away).wormholes$pendingLight()).thenReturn(queued);
        var field = ClientLevel.class.getDeclaredField("lightUpdateQueue");
        field.setAccessible(true);
        field.set(away, queued);
        doCallRealMethod().when(away).pollLightUpdates();
    }

    @Test
    public void betweenTicksOneVanillaBatchRunsInItsOwnWorldThenSettledFramesCostNoUpdates() {
        try (var scope = new ResidentLevelsOpenCloseTest.Scope(home)) {
            var residents = scope.residents();
            var executed = new AtomicInteger();
            for (int i = 0; i < 17; i++) {
                queued.add(() -> {
                    assertSame(away, scope.minecraft.level);
                    assertSame(away, scope.connection.getLevel());
                    assertSame(home, residents.activeLevel());
                    ResidentLighting.prepare(residents, away);
                    executed.incrementAndGet();
                });
            }
            ResidentLighting.prepare(residents, away);
            assertEquals(10, executed.get());
            assertSame(home, scope.minecraft.level);
            assertSame(home, scope.connection.getLevel());
            ResidentLighting.prepare(residents, away);
            assertEquals(17, executed.get());
            for (int frame = 0; frame < 100; frame++) ResidentLighting.prepare(residents, away);
            verify(light, times(2)).runLightUpdates();
            verify(away, times(2)).pollLightUpdates();
            verify(away, never()).tickEntities();
            when(light.hasLightWork()).thenReturn(true);
            ResidentLighting.prepare(residents, away);
            verify(light, times(3)).runLightUpdates();
        }
    }

    @Test
    public void anOutgoingWorldOrTheMainWorldIsNeverPolledDuringPreparation() {
        try (var scope = new ResidentLevelsOpenCloseTest.Scope(home)) {
            var residents = scope.residents();
            residents.crossing(away);
            queued.add(() -> { throw new AssertionError("wrong world"); });
            ResidentLighting.prepare(residents, away);
            ResidentLighting.prepare(residents, home);
            assertEquals(1, queued.size());
            verify(light, never()).runLightUpdates();
        }
    }

    @Test
    public void disconnectLeavesWorkQueuedWithoutEnteringTheOtherWorld() {
        try (var scope = new ResidentLevelsOpenCloseTest.Scope(home)) {
            var residents = scope.residents();
            queued.add(() -> { throw new AssertionError("no connection"); });
            when(scope.minecraft.getConnection()).thenReturn(null);
            ResidentLighting.prepare(residents, away);
            assertEquals(1, queued.size());
            assertFalse(residents.routing());
            assertSame(home, scope.minecraft.level);
            verify(light, never()).runLightUpdates();
        }
    }

    @Test
    public void aFailedCallbackRestoresTheWorldAndDoesNotConsumeFollowingWork() {
        try (var scope = new ResidentLevelsOpenCloseTest.Scope(home)) {
            var residents = scope.residents();
            queued.add(() -> { throw new IllegalStateException("queued light"); });
            queued.add(() -> assertSame(away, scope.connection.getLevel()));
            ResidentLighting.prepare(residents, away);
            verify(light, never()).runLightUpdates();
            assertFalse(residents.routing());
            assertSame(home, scope.minecraft.level);
            assertSame(home, scope.connection.getLevel());
            assertEquals(1, queued.size());
            ResidentLighting.prepare(residents, away);
            assertEquals(0, queued.size());
            verify(light).runLightUpdates();
        }
    }
}
