package art.arcane.wormholes.modded.seamless;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.world.level.ChunkPos;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class HeldChunksTest {
    private static final long CHUNK = ChunkPos.pack(6, 1);
    private static final long OTHER = ChunkPos.pack(-3, 4);

    @Test
    public void unchangedHeldChunkSkipsItsReadySendOnce() {
        HeldChunks held = new HeldChunks();
        held.hold(CHUNK, 100L);

        assertEquals(HeldChunks.Ready.SKIP, held.ready(CHUNK, false, 0L));
        assertEquals(HeldChunks.Ready.SEND, held.ready(CHUNK, false, 0L));
    }

    @Test
    public void changeDroppedAfterTheHoldRefreshesTheHeldColumnAndReleasesTheHold() {
        HeldChunks held = new HeldChunks();
        held.hold(CHUNK, 100L);

        assertEquals(HeldChunks.Ready.REFRESH, held.ready(CHUNK, true, 150L));
        assertEquals(HeldChunks.Ready.SEND, held.ready(CHUNK, false, 0L));
    }

    @Test
    public void changeDroppedInTheSameInstantAsTheHoldRefreshes() {
        HeldChunks held = new HeldChunks();
        held.hold(CHUNK, 100L);

        assertEquals(HeldChunks.Ready.REFRESH, held.ready(CHUNK, true, 100L));
    }

    @Test
    public void changeDroppedBeforeTheHoldStillSkips() {
        HeldChunks held = new HeldChunks();
        held.hold(CHUNK, 100L);

        assertEquals(HeldChunks.Ready.SKIP, held.ready(CHUNK, true, 40L));
    }

    @Test
    public void staleHeldColumnRefreshesEvenWithoutALaterChange() {
        HeldChunks held = new HeldChunks();
        held.holdStale(CHUNK, 100L);

        assertEquals(HeldChunks.Ready.REFRESH, held.ready(CHUNK, false, 0L));
        assertEquals(HeldChunks.Ready.SEND, held.ready(CHUNK, false, 0L));
    }

    @Test
    public void currentHoldReplacesAnEarlierStaleHold() {
        HeldChunks held = new HeldChunks();
        held.holdStale(CHUNK, 100L);
        held.hold(CHUNK, 200L);

        assertEquals(HeldChunks.Ready.SKIP, held.ready(CHUNK, true, 150L));
    }

    @Test
    public void orderingSurvivesNanoTimeWrap() {
        HeldChunks held = new HeldChunks();
        held.hold(CHUNK, Long.MAX_VALUE - 10L);

        assertEquals(HeldChunks.Ready.REFRESH, held.ready(CHUNK, true, Long.MIN_VALUE + 10L));
    }

    @Test
    public void chunkThatWasNeverHeldIsSentThroughTheVanillaQueue() {
        HeldChunks held = new HeldChunks();
        held.hold(OTHER, 100L);

        assertEquals(HeldChunks.Ready.SEND, held.ready(CHUNK, false, 0L));
        assertEquals(HeldChunks.Ready.SKIP, held.ready(OTHER, false, 0L));
    }

    @Test
    public void releasedAndClearedChunksAreSent() {
        HeldChunks held = new HeldChunks();
        held.holdStale(CHUNK, 100L);
        held.hold(OTHER, 100L);

        held.release(CHUNK);
        assertEquals(HeldChunks.Ready.SEND, held.ready(CHUNK, false, 0L));
        held.clear();
        assertEquals(HeldChunks.Ready.SEND, held.ready(OTHER, false, 0L));
    }

    @Test
    public void newHoldReplacesTheEarlierHoldTime() {
        HeldChunks held = new HeldChunks();
        held.hold(CHUNK, 100L);
        held.hold(CHUNK, 200L);

        assertEquals(HeldChunks.Ready.REFRESH, held.ready(CHUNK, true, 200L));
    }

    @Test
    public void onlyColumnsActuallySentCanBeInherited() {
        HeldChunks held = new HeldChunks();
        held.sent(OTHER);
        held.sent(OTHER);
        var departed = held.depart(LongSet.of(0L, CHUNK));
        assertEquals(LongSet.of(OTHER), departed.sent());
        assertEquals(LongSet.of(), departed.refresh());
    }

    @Test
    public void departurePreservesBothPendingRefreshesAndStaleInheritedColumns() {
        HeldChunks held = new HeldChunks();
        held.hold(0L, 10L);
        held.sent(OTHER);
        held.holdStale(CHUNK, 11L);
        var pending = new LongOpenHashSet(LongSet.of(OTHER, -1L));
        var departed = held.depart(pending);
        pending.clear();
        held.sent(CHUNK);
        held.release(OTHER);
        assertEquals(LongSet.of(0L, OTHER, CHUNK), departed.sent());
        assertEquals(LongSet.of(CHUNK, OTHER), departed.refresh());
        assertEquals(HeldChunks.Ready.SEND, held.ready(0, false, 0L));
        var reverse = held.depart(LongSet.of());
        assertEquals(LongSet.of(CHUNK), reverse.sent());
        assertEquals(LongSet.of(), reverse.refresh());
    }

    @Test
    public void firstSendQueueCanBeMuchLargerThanTheDeliveredView() {
        HeldChunks held = new HeldChunks();
        held.sent(OTHER);
        LongOpenHashSet pending = new LongOpenHashSet();
        for (int index = 0; index < 4096; index++) {
            pending.add(index);
        }
        pending.add(OTHER);
        var departed = held.depart(pending);
        assertEquals(LongSet.of(OTHER), departed.sent());
        assertEquals(LongSet.of(OTHER), departed.refresh());
        assertEquals(4097, pending.size());
    }

    @Test
    public void readyRefreshAndSkipKeepTheNowCurrentColumnOnReversal() {
        HeldChunks held = new HeldChunks();
        held.hold(OTHER, 10L);
        held.holdStale(CHUNK, 10L);
        assertEquals(HeldChunks.Ready.SKIP, held.ready(OTHER, false, 0L));
        assertEquals(HeldChunks.Ready.REFRESH, held.ready(CHUNK, false, 0L));
        var departed = held.depart(LongSet.of());
        assertEquals(LongSet.of(OTHER, CHUNK), departed.sent());
        assertEquals(LongSet.of(), departed.refresh());
    }

    @Test
    public void aVanillaResendSupersedesAStaleHold() {
        HeldChunks held = new HeldChunks();
        held.holdStale(CHUNK, 10L);
        held.sent(CHUNK);
        assertEquals(HeldChunks.Ready.SEND, held.ready(CHUNK, false, 0L));
        assertEquals(LongSet.of(), held.depart(LongSet.of()).refresh());
    }

    @Test
    public void dropsAndOrdinaryWorldChangesForgetDeliveryAtMatchingCoordinates() {
        HeldChunks held = new HeldChunks();
        held.sent(OTHER);
        held.holdStale(CHUNK, 10L);
        held.release(CHUNK);
        assertEquals(LongSet.of(OTHER), held.depart(LongSet.of(CHUNK)).sent());
        held.holdStale(OTHER, 11L);
        held.sent(CHUNK);
        held.clear();
        var afterRespawn = held.depart(LongSet.of(OTHER));
        assertEquals(LongSet.of(), afterRespawn.sent());
        assertEquals(LongSet.of(), afterRespawn.refresh());
    }
}
