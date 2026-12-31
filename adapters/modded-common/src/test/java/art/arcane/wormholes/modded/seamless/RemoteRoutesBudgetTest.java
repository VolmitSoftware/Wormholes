package art.arcane.wormholes.modded.seamless;

import art.arcane.wormholes.modded.MinecraftTestBase;
import it.unimi.dsi.fastutil.longs.LongList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.world.level.ChunkPos;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class RemoteRoutesBudgetTest extends MinecraftTestBase {
    @Test
    public void planTakesTheNearestUndeliveredColumnsWithinTheChunkBudget() {
        RouteStream stream = new RouteStream(new RouteWindow(0, 0, 3));

        LongList first = stream.plan(8, column -> true);
        assertEquals(8, first.size());
        assertEquals(ChunkPos.pack(0, 0), first.getLong(0));
        for (int index = 0; index < first.size(); index++) {
            stream.markDelivered(first.getLong(index));
        }
        LongList second = stream.plan(8, column -> true);
        for (int index = 0; index < second.size(); index++) {
            assertFalse(first.contains(second.getLong(index)));
            assertTrue(Math.max(Math.abs(ChunkPos.getX(second.getLong(index))), Math.abs(ChunkPos.getZ(second.getLong(index)))) >= 1);
        }
    }

    @Test
    public void clientAcknowledgementHintCapsTheConfiguredBudgetAndIsClamped() {
        RouteStream stream = new RouteStream(new RouteWindow(0, 0, 2));

        assertEquals(8, stream.chunkBudget(8));
        stream.ack(3);
        assertEquals(3, stream.chunkBudget(8));
        stream.ack(0);
        assertEquals(1, stream.chunkBudget(8));
        stream.ack(500);
        assertEquals(8, stream.chunkBudget(8));
        assertEquals(64, stream.chunkBudget(200));
    }

    @Test
    public void planFillsTheBudgetPastNearerColumnsThatCannotBeSentYet() {
        RouteStream stream = new RouteStream(new RouteWindow(0, 0, 3));
        LongList keys = stream.retained().keys();
        LongOpenHashSet blocked = new LongOpenHashSet();
        for (int index = 0; index < 12; index++) {
            blocked.add(keys.getLong(index));
        }

        LongList plan = stream.plan(8, key -> !blocked.contains(key));

        assertEquals(8, plan.size());
        for (int index = 0; index < plan.size(); index++) {
            assertEquals(keys.getLong(12 + index), plan.getLong(index));
        }
        blocked.clear();
        assertEquals(keys.getLong(0), stream.plan(8, key -> !blocked.contains(key)).getLong(0));
    }

    @Test
    public void aColumnThatFailedToSendWaitsForItsNextChangeInsteadOfCountingAsDelivered() {
        RouteStream stream = new RouteStream(new RouteWindow(0, 0, 1));
        long key = ChunkPos.pack(0, 0);

        stream.failed(key);

        assertFalse(stream.delivered(key));
        assertFalse(stream.needs(key));
        assertFalse(stream.plan(64, column -> true).contains(key));
        assertFalse(stream.changed(key));
        assertTrue(stream.needs(key));
        assertTrue(stream.plan(64, column -> true).contains(key));
    }

    @Test
    public void theStreamVersionMovesOnlyWhenDeliveryStateChanges() {
        RouteStream stream = new RouteStream(new RouteWindow(0, 0, 1));
        long key = ChunkPos.pack(0, 0);
        long initial = stream.version();

        stream.markDelivered(key);
        long delivered = stream.version();
        stream.live(key, true);

        assertTrue(delivered != initial);
        assertEquals(delivered, stream.version());
        stream.changed(key);
        assertTrue(stream.version() != delivered);
    }

    @Test
    public void windowShapeIsComparedWithoutBuildingAWindow() {
        RouteWindow window = new RouteWindow(3, -2, 4);

        assertTrue(window.matches(3, -2, 4));
        assertFalse(window.matches(3, -2, 5));
        assertFalse(window.matches(4, -2, 4));
    }

    @Test
    public void changedColumnsAreResentWithAHigherRevision() {
        RouteStream stream = new RouteStream(new RouteWindow(0, 0, 1));
        long key = ChunkPos.pack(1, 0);

        assertEquals(1, stream.markDelivered(key));
        assertTrue(stream.delivered(key));
        assertFalse(stream.needs(key));
        assertTrue(stream.changed(key));
        assertFalse(stream.delivered(key));
        assertTrue(stream.needs(key));
        assertTrue(stream.plan(64, column -> true).contains(key));
        assertEquals(2, stream.markDelivered(key));
        assertFalse(stream.changed(ChunkPos.pack(9, 9)));
    }

    @Test
    public void aDeliveredColumnStaysOnTheClientWhileItWaitsForAResend() {
        RouteStream stream = new RouteStream(new RouteWindow(0, 0, 3));
        long changed = ChunkPos.pack(0, 0);
        long relit = ChunkPos.pack(1, 0);
        long leaving = ChunkPos.pack(3, 0);
        stream.markDelivered(changed);
        stream.markDelivered(relit);
        stream.markDelivered(leaving);

        stream.changed(changed);
        stream.lightChanged(relit, false, true, 0);
        stream.window(new RouteWindow(0, 0, 1), new RouteWindow(0, 0, 1), 10L);

        assertFalse(stream.delivered(changed));
        assertTrue(stream.present(changed));
        assertTrue(stream.delivered(relit));
        assertTrue(stream.lightPlan(64, column -> true).contains(relit));
        assertTrue(stream.present(leaving));
        assertFalse(stream.present(ChunkPos.pack(0, 1)));
        stream.forgets(10L + RouteStream.FORGET_HYSTERESIS_TICKS);
        assertFalse(stream.present(leaving));
        stream.clear();
        assertFalse(stream.present(changed));
    }

    @Test
    public void columnsLeavingTheWindowAreForgottenOnlyAfterTheHysteresis() {
        RouteStream stream = new RouteStream(new RouteWindow(0, 0, 3));
        long edge = ChunkPos.pack(4, 0);
        stream.markDelivered(edge);
        stream.markDelivered(ChunkPos.pack(0, 0));

        stream.window(new RouteWindow(0, 0, 1), new RouteWindow(0, 0, 1), 100L);
        assertTrue(stream.forgets(100L + RouteStream.FORGET_HYSTERESIS_TICKS - 1).isEmpty());
        stream.window(new RouteWindow(0, 0, 3), new RouteWindow(0, 0, 3), 120L);
        assertTrue(stream.forgets(1_000L).isEmpty());
        stream.window(new RouteWindow(0, 0, 1), new RouteWindow(0, 0, 1), 200L);
        LongList forgotten = stream.forgets(200L + RouteStream.FORGET_HYSTERESIS_TICKS);
        assertEquals(1, forgotten.size());
        assertEquals(edge, forgotten.getLong(0));
        assertEquals(0, stream.revision(edge));
        assertTrue(stream.delivered(ChunkPos.pack(0, 0)));
    }

    @Test
    public void aNarrowerWindowStopsNewColumnsButKeepsDeliveredOnesCurrent() {
        RouteStream stream = new RouteStream(new RouteWindow(0, 0, 3));
        long far = ChunkPos.pack(3, 0);
        long near = ChunkPos.pack(0, 0);
        long undelivered = ChunkPos.pack(3, 3);
        stream.markDelivered(far);
        stream.markDelivered(near);

        stream.window(new RouteWindow(0, 0, 1), new RouteWindow(0, 0, 3), 10L);

        assertTrue(stream.forgets(10_000L).isEmpty());
        assertTrue(stream.delivered(far));
        assertFalse(stream.needs(undelivered));
        assertFalse(stream.needs(far));
        stream.changed(far);
        assertTrue(stream.needs(far));
        assertTrue(stream.plan(64, column -> true).contains(far));
        assertFalse(stream.plan(64, column -> true).contains(undelivered));
    }

    @Test
    public void aWindowThatGrowsByOneChunkSendsOnlyItsNewColumns() {
        RouteWindow full = new RouteWindow(0, 0, 6);
        RouteWindow before = new RouteWindow(0, 0, 3);
        RouteWindow after = new RouteWindow(0, 0, 4);
        RouteStream stream = new RouteStream(before);
        stream.window(before, full, 0L);
        before.keys().forEach((long key) -> stream.markDelivered(key));

        stream.window(after, full, 10L);

        LongList planned = stream.plan(1_000, column -> true);
        assertEquals(after.keys().size() - before.keys().size(), planned.size());
        assertTrue(planned.longStream().noneMatch(before::contains));
        assertTrue(before.keys().longStream().allMatch(key -> stream.revision(key) == 1 && stream.delivered(key)));
        assertTrue(stream.forgets(10_000L).isEmpty());
    }

    @Test(expected = IllegalArgumentException.class)
    public void aWindowWiderThanItsRetainedWindowIsRejected() {
        new RouteStream(new RouteWindow(0, 0, 3)).window(new RouteWindow(0, 0, 3), new RouteWindow(0, 0, 2), 0L);
    }

    @Test
    public void adoptedColumnsOutsideTheWindowLeaveAfterTheHysteresis() {
        RouteStream stream = new RouteStream(new RouteWindow(0, 0, 1));
        long inside = ChunkPos.pack(0, 1);
        long outside = ChunkPos.pack(8, 8);

        stream.adopt(inside, 50L);
        stream.adopt(outside, 50L);

        assertTrue(stream.delivered(inside));
        assertTrue(stream.delivered(outside));
        assertTrue(stream.forgets(50L + RouteStream.FORGET_HYSTERESIS_TICKS - 1).isEmpty());
        assertEquals(1, stream.forgets(50L + RouteStream.FORGET_HYSTERESIS_TICKS).size());
        assertTrue(stream.delivered(inside));
    }

    @Test
    public void onlyDeliveredTickingColumnsAreTrustedToLiveBroadcasts() {
        RouteStream stream = new RouteStream(new RouteWindow(0, 0, 1));
        long key = ChunkPos.pack(0, 0);

        stream.live(key, true);
        assertFalse(stream.live(key));
        stream.markDelivered(key);
        stream.live(key, false);
        assertFalse(stream.live(key));
        stream.live(key, true);
        assertTrue(stream.live(key));
        stream.changed(key);
        assertFalse(stream.live(key));
        stream.markDelivered(key);
        stream.live(key, true);
        stream.window(new RouteWindow(9, 9, 1), new RouteWindow(9, 9, 1), 0L);
        stream.forgets(RouteStream.FORGET_HYSTERESIS_TICKS);
        assertFalse(stream.live(key));
    }
}
