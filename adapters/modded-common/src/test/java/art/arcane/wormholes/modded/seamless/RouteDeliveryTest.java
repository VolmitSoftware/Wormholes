package art.arcane.wormholes.modded.seamless;

import art.arcane.optics.math.CellKeys;
import art.arcane.optics.math.Vec3d;
import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.wormholes.network.client.RemoteViewOptions;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.world.level.ChunkPos;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.*;

public class RouteDeliveryTest extends MinecraftTestBase {
    private final List<Integer> handles = new ArrayList<>();
    private final List<Long> columns = new ArrayList<>();
    private int delay;
    private int size = 1024;
    private int lights;
    private final RouteDelivery delivery = new RouteDelivery(new RouteDelivery.Sender() {
        public boolean ready(RemoteRoute route, long key) {
            return delay != route.handle();
        }

        public boolean ticking(RemoteRoute route, long key) {
            return true;
        }

        public int column(RemoteRoute route, long key) {
            handles.add(route.handle());
            columns.add(key);
            return size;
        }

        public int light(RemoteRoute route, long key, RouteStream.LightSections sections) {
            lights++;
            return size;
        }
    });

    private static RemoteRoute route(int handle) {
        return new RemoteRoute(new RemoteRoute.Key(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()), null,
            new Vec3d(-16, 90, -33), new RouteWindow(-1, -3, 12), handle);
    }

    private void send(long tick, RemoteViewOptions options, List<RemoteRoute> all, RemoteRoute... ranked) {
        handles.clear();
        columns.clear();
        delivery.begin(options, tick);
        for (RemoteRoute route : ranked) delivery.include(route);
        delivery.send(all);
        assertTrue(handles.size() <= options.chunksPerTick());
    }

    @Test
    public void finalLandingUsesTheActualNegativeChunkAndSharesTheTickWithRearming() {
        var route = route(1);
        route.opened(true);
        route.stream().markDelivered(ChunkPos.pack(-1, -3));
        var all = List.of(route);
        var options = RemoteViewOptions.DEFAULT;
        delay = route.handle();
        send(20, options, all, route);
        assertTrue(columns.isEmpty());
        delay = 0;
        delivery.landing(route, -2, -4, options, 20);
        assertEquals(8, columns.size());
        assertEquals(ChunkPos.pack(-2, -4), columns.getFirst().longValue());
        for (int x = -3; x <= -1; x++) {
            for (int z = -5; z <= -3; z++) assertTrue(route.stream().delivered(ChunkPos.pack(x, z)));
        }
        send(20, options, all, route);
        assertTrue(columns.isEmpty());
        send(21, options, all, route);
        assertEquals(8, columns.size());
    }

    @Test
    public void landingHonorsTheSameHintAndByteBudgetBeforeAndAfterTheViewUpdate() {
        var first = route(1);
        var second = route(2);
        first.opened(true);
        second.opened(true);
        first.stream().ack(2);
        var options = RemoteViewOptions.DEFAULT;
        delivery.landing(first, -1, -3, options, 31);
        assertEquals(List.of(1, 1), handles);
        send(31, options, List.of(first), first);
        delivery.landing(first, -1, -3, options, 31);
        assertTrue(columns.isEmpty());
        size = options.bytesPerTick();
        delivery.landing(second, -1, -3, options, 31);
        assertEquals(List.of(2), handles);
        delivery.landing(second, -1, -3, options, 31);
        assertEquals(List.of(2), handles);
        delivery.landing(first, -1, -3, options, 32);
        assertEquals(List.of(2, 1), handles);
    }

    @Test
    public void landingSkipsClosedLocalUnopenedFailedAndUnreadyColumns() {
        var route = route(1);
        var options = RemoteViewOptions.DEFAULT;
        delivery.landing(route, -1, -3, options, 2);
        delivery.landing(route(0), -1, -3, options, 2);
        assertTrue(columns.isEmpty());
        route.opened(true);
        delay = 1;
        delivery.landing(route, -1, -3, options, 2);
        assertTrue(columns.isEmpty());
        delay = 0;
        size = RoutedSends.FAILED;
        delivery.landing(route, -1, -3, options, 2);
        assertEquals(8, columns.size());
        assertEquals(0, route.stream().deliveredCount());
        size = 1;
        delivery.landing(route, -1, -3, options, 3);
        assertEquals(1, route.stream().deliveredCount());
        route.close();
        delivery.landing(route, -1, -3, options, 4);
        assertEquals(9, columns.size());
    }

    @Test
    public void aLaterPortalGetsItsLandingBeforeBulkOrLingeringViews() {
        var lingering = route(1);
        lingering.lingerUntil(RouteStream.FORGET_HYSTERESIS_TICKS);
        var first = route(2);
        var near = route(3);
        var all = List.of(lingering, first, near);
        send(0, RemoteViewOptions.DEFAULT, all, near, first);
        assertEquals(8, columns.size());
        assertEquals(ChunkPos.pack(-1, -3), columns.getFirst().longValue());
        assertTrue(handles.stream().allMatch(handle -> handle == 3));
        send(1, RemoteViewOptions.DEFAULT, all, near, first);
        assertEquals(3, handles.getFirst().intValue());
        assertEquals(2, handles.get(1).intValue());
        assertEquals(9, near.stream().deliveredCount());
        assertEquals(0, lingering.stream().deliveredCount());
        for (int i = 0; i < 9; i++) assertTrue(near.stream().live(near.window().keys().getLong(i)));
        // Backing out changes priority immediately and keeps both sets of previous receipts.
        send(2, RemoteViewOptions.DEFAULT, all, first, near);
        assertEquals(2, handles.getFirst().intValue());
        assertTrue(first.stream().deliveredCount() >= 9);
        assertTrue(near.stream().deliveredCount() >= 9);
        assertEquals(2, first.handle());
        assertEquals(3, near.handle());
    }

    @Test
    public void unreadyLandingDoesNotBlockOtherViewsAndComesFirstWhenReady() {
        var slow = route(4);
        var ready = route(1);
        var all = List.of(ready, slow);
        delay = slow.handle();
        send(1, RemoteViewOptions.DEFAULT, all, slow, ready);
        assertEquals(8, ready.stream().deliveredCount());
        assertEquals(0, slow.stream().deliveredCount());
        delay = 0;
        send(2, RemoteViewOptions.DEFAULT, all, slow, ready);
        assertEquals(4, handles.getFirst().intValue());
        assertEquals(8, slow.stream().deliveredCount());
    }

    @Test
    public void lightAndBulkShareTheAcknowledgedLimitAcrossBothPasses() {
        var near = route(1);
        var far = route(2);
        var all = List.of(near, far);
        near.stream().ack(1);
        far.stream().ack(2);
        long center = near.window().keys().getLong(0);
        near.stream().markDelivered(center);
        near.stream().lightChanged(center, false, true, 2);
        send(1, RemoteViewOptions.DEFAULT, all, near, near, far, route(0));
        assertEquals(List.of(1, 2, 2), handles);
        assertEquals(0, lights);
        for (long key : near.window().keys()) {
            if (key != center) near.stream().markDelivered(key);
        }
        send(2, RemoteViewOptions.DEFAULT, all, far, near);
        assertEquals(List.of(2, 2), handles);
        assertEquals(1, lights);
    }

    @Test
    public void byteExhaustionLeavesEveryUnsentColumnEligible() {
        var first = route(2);
        var second = route(3);
        var all = List.of(first, second);
        size = RemoteViewOptions.DEFAULT.bytesPerTick();
        for (int tick = 0; tick < 18; tick++) {
            send(tick, RemoteViewOptions.DEFAULT, all, first, second);
            assertEquals(1, handles.size());
            assertEquals(tick < 9 ? 2 : 3, handles.getFirst().intValue());
            assertEquals(tick + 1, first.stream().deliveredCount() + second.stream().deliveredCount());
        }
    }

    @Test
    public void fourActivePortalsShareASingleColumnBudgetOnceTheLandingAreasAreReady() {
        var all = List.of(route(1), route(2), route(3), route(4));
        RemoteViewOptions one = new RemoteViewOptions(true, 4, 1, 32768);
        for (int tick = 0; tick < 76; tick++) {
            send(tick, one, all, all.toArray(RemoteRoute[]::new));
            assertEquals(1, handles.size());
        }
        for (RemoteRoute route : all) assertEquals(19, route.stream().deliveredCount());
    }

    @Test
    public void idleActiveViewsLeaveRoomForAReversalAndFailedColumnsNeverBecomeResident() {
        var first = route(3);
        var back = route(1);
        back.lingerUntil(30);
        for (long key : first.window().keys()) first.stream().markDelivered(key);
        send(0, RemoteViewOptions.DEFAULT, List.of(back, first), first);
        assertEquals(8, back.stream().deliveredCount());
        back.lingerUntil(Long.MAX_VALUE);
        size = RoutedSends.FAILED;
        send(1, RemoteViewOptions.DEFAULT, List.of(back, first), back, first);
        assertEquals(8, back.stream().deliveredCount());
        for (long key : columns) assertFalse(back.stream().canHandOver(key));
    }

    @Test
    public void returnLeasesOnlyTrackedTransmissionsAndPlansMissingOrStaleTerrain() {
        var route = route(1);
        var held = new HeldChunks();
        long landing = ChunkPos.pack(-1, -3);
        long current = ChunkPos.pack(-2, -3);
        long dropped = ChunkPos.pack(-2, -2);
        long missing = ChunkPos.pack(-1, -2);
        long outside = ChunkPos.pack(45, 56);
        held.holdStale(landing, 10L);
        held.hold(current, 11L);
        held.sent(dropped);
        held.sent(outside);

        long[] leaseKeys = route.adoptColumns(held.depart(LongSet.of()), key -> key != dropped, 1L);
        assertEquals(LongSet.of(CellKeys.chunkKey(-1, -3), CellKeys.chunkKey(-2, -3)), LongSet.of(leaseKeys));
        assertTrue(route.stream().present(landing));
        assertTrue(route.stream().canHandOver(landing));
        assertFalse(route.stream().delivered(landing));
        assertTrue(route.stream().delivered(current));
        assertTrue(route.stream().delivered(outside));
        assertFalse(route.stream().present(dropped));
        assertFalse(route.stream().present(missing));

        send(2L, new RemoteViewOptions(true, 1, 10, 192 * 1024), List.of(route), route);
        assertTrue(columns.contains(landing));
        assertTrue(columns.contains(missing));
        assertTrue(columns.contains(dropped));
        assertFalse(columns.contains(current));
        assertFalse(columns.contains(outside));
        assertTrue(route.stream().delivered(landing));
        assertTrue(route.stream().forgets(1L + RouteStream.FORGET_HYSTERESIS_TICKS).contains(outside));
    }
}
