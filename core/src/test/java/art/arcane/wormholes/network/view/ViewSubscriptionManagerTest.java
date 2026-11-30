package art.arcane.wormholes.network.view;

import art.arcane.wormholes.network.NetworkManager;
import art.arcane.wormholes.network.WireCapability;
import art.arcane.wormholes.network.WireMessage;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import art.arcane.optics.math.BlockBox;
import org.mockito.Mockito;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

final class ViewSubscriptionManagerTest {
    @Test
    void largerViewersExpandImmediatelyAndReleaseExtentAfterTheirGrace() {
        NetworkManager network = mock(NetworkManager.class);
        RemoteViewCache<String, Object, Object> cache = mock(RemoteViewCache.class);
        RemoteViewCache.RemoteView<String, Object, Object> view = mock(RemoteViewCache.RemoteView.class);
        UUID portal = UUID.randomUUID();
        when(cache.getOrCreate("peer", portal)).thenReturn(view);
        when(view.hasData()).thenReturn(true);
        AtomicLong clock = new AtomicLong(1000L);
        ViewSubscriptionManager<String, Object, Object> subscriptions = new ViewSubscriptionManager<>(network, cache, clock::get);
        subscriptions.touch("peer", portal, new ViewSubscriptionManager.Request(5, 0, ViewSide.BOTH));
        subscriptions.touch("peer", portal, new ViewSubscriptionManager.Request(5, 160, ViewSide.BOTH));
        clock.addAndGet(4000L);
        subscriptions.touch("peer", portal, new ViewSubscriptionManager.Request(5, 64, ViewSide.BOTH));
        verify(network, times(2)).send(eq("peer"), any());
        clock.addAndGet(1100L);
        subscriptions.touch("peer", portal, new ViewSubscriptionManager.Request(5, 64, ViewSide.BOTH));
        ArgumentCaptor<WireMessage> sent = ArgumentCaptor.forClass(WireMessage.class);
        verify(network, times(3)).send(eq("peer"), sent.capture());
        assertEquals(new WireMessage.ViewSubscribe(portal, 0, null), sent.getAllValues().get(0));
        assertEquals(new WireMessage.ViewSubscribe(portal, 160, null), sent.getAllValues().get(1));
        assertEquals(new WireMessage.ViewSubscribe(portal, 64, null), sent.getAllValues().get(2));
        clock.addAndGet(5100L);
        subscriptions.sweep();
        verify(network).send("peer", new WireMessage.ViewUnsubscribe(portal));
        verify(cache).remove("peer", portal);
        subscriptions.touch("peer", portal, new ViewSubscriptionManager.Request(5, 0, ViewSide.BOTH));
        verify(network, times(2)).send("peer", new WireMessage.ViewSubscribe(portal, 0, null));
    }

    @Test
    void personalViewWaitsForTheAnchorAndIsBoundedPerViewer() {
        NetworkManager network = mock(NetworkManager.class);
        RemoteViewCache<String, Object, Object> cache = mock(RemoteViewCache.class);
        RemoteViewCache.RemoteView<String, Object, Object> view = mock(RemoteViewCache.RemoteView.class);
        UUID portal = UUID.randomUUID();
        UUID player = UUID.randomUUID();
        UUID viewId = ViewSubscriptionManager.personalViewId(portal, player);
        when(cache.getOrCreate("peer", viewId)).thenReturn(view);
        when(network.peerSupports("peer", WireCapability.VIEW_PERSONAL)).thenReturn(true);
        AtomicLong clock = new AtomicLong(1000L);
        ViewSubscriptionManager<String, Object, Object> subscriptions = new ViewSubscriptionManager<>(network, cache, clock::get);
        ViewSubscriptionManager.Request request = new ViewSubscriptionManager.Request(5, 400, ViewSide.BOTH);

        assertTrue(subscriptions.touchPersonal("peer", portal, player, request).pending());
        verify(network).send("peer", new WireMessage.ViewSubscribePersonal(viewId, portal, player,
            ViewSubscriptionManager.PERSONAL_MESH_LIMIT, null));
        assertNull(subscriptions.touchPersonal("old-peer", portal, player, request));

        subscriptions.onAnchor("peer", new WireMessage.ViewAnchor(viewId, true, 10.5D, 70.0D, -4.5D, null));
        ViewSubscriptionManager.PersonalView<String, Object, Object> personal = subscriptions.touchPersonal("peer", portal, player, request);
        assertFalse(personal.pending());
        assertEquals(viewId, personal.viewId());
        assertSame(view, personal.view());
        assertEquals(70.0D, personal.originY());
        assertNotEquals(viewId, ViewSubscriptionManager.personalViewId(portal, UUID.randomUUID()));

        subscriptions.onAnchor("peer", new WireMessage.ViewAnchor(viewId, true, 90.5D, 64.0D, 12.5D, null));
        verify(cache).remove("peer", viewId);

        clock.addAndGet(5100L);
        subscriptions.sweep();
        verify(network).send("peer", new WireMessage.ViewUnsubscribe(viewId));
    }

    @Test
    void playerUnknownToThePeerFallsBackAndIsRetriedSlowly() {
        NetworkManager network = mock(NetworkManager.class);
        RemoteViewCache<String, Object, Object> cache = mock(RemoteViewCache.class);
        RemoteViewCache.RemoteView<String, Object, Object> view = mock(RemoteViewCache.RemoteView.class);
        UUID portal = UUID.randomUUID();
        UUID player = UUID.randomUUID();
        UUID viewId = ViewSubscriptionManager.personalViewId(portal, player);
        when(cache.getOrCreate("peer", viewId)).thenReturn(view);
        when(network.peerSupports("peer", WireCapability.VIEW_PERSONAL)).thenReturn(true);
        AtomicLong clock = new AtomicLong(1000L);
        ViewSubscriptionManager<String, Object, Object> subscriptions = new ViewSubscriptionManager<>(network, cache, clock::get);
        ViewSubscriptionManager.Request request = new ViewSubscriptionManager.Request(60, 0, ViewSide.BOTH);

        subscriptions.touchPersonal("peer", portal, player, request);
        subscriptions.onAnchor("peer", WireMessage.ViewAnchor.missing(viewId));
        clock.addAndGet(6000L);
        assertNull(subscriptions.touchPersonal("peer", portal, player, request));
        verify(network, times(1)).send(eq("peer"), any());
        clock.addAndGet(30_000L);
        assertNull(subscriptions.touchPersonal("peer", portal, player, request));
        verify(network, times(2)).send(eq("peer"), any());
    }

    private static WireMessage.ViewSubscribe shared(UUID portal, int meshDistance, ViewSide side, int reach) {
        return new WireMessage.ViewSubscribe(portal, meshDistance, new WireMessage.ViewDemand(side, reach));
    }

    private static ViewSubscriptionManager.Request seen(ViewSide side) {
        return new ViewSubscriptionManager.Request(5, 0, side);
    }

    @Test
    void sharedViewGrowsToBothOnlyAfterTheDwellAndNeverShrinksBack() {
        NetworkManager network = mock(NetworkManager.class);
        RemoteViewCache<String, Object, Object> cache = mock(RemoteViewCache.class);
        RemoteViewCache.RemoteView<String, Object, Object> view = mock(RemoteViewCache.RemoteView.class);
        UUID portal = UUID.randomUUID();
        when(cache.getOrCreate("peer", portal)).thenReturn(view);
        when(view.hasData()).thenReturn(true);
        when(network.peerSupports("peer", WireCapability.VIEW_DEMAND)).thenReturn(true);
        AtomicLong clock = new AtomicLong(1000L);
        ViewSubscriptionManager<String, Object, Object> subscriptions = new ViewSubscriptionManager<>(network, cache, clock::get);

        subscriptions.touch("peer", portal, seen(ViewSide.BACK));
        for (long time = 1100L; time < 2600L; time += 100L) {
            clock.set(time);
            subscriptions.touch("peer", portal, seen(time % 200L == 0L ? ViewSide.BACK : ViewSide.FRONT));
        }
        verify(network, times(1)).send(eq("peer"), any());
        clock.set(2700L);
        subscriptions.touch("peer", portal, seen(ViewSide.FRONT));
        for (long time = 2800L; time < 20_000L; time += 100L) {
            clock.set(time);
            subscriptions.touch("peer", portal, seen(ViewSide.BACK));
        }
        ArgumentCaptor<WireMessage> sent = ArgumentCaptor.forClass(WireMessage.class);
        verify(network, times(2)).send(eq("peer"), sent.capture());
        assertEquals(shared(portal, 0, ViewSide.BACK, 255), sent.getAllValues().get(0));
        assertEquals(shared(portal, 0, ViewSide.BOTH, 255), sent.getAllValues().get(1));
    }

    @Test
    void singleObserverSwitchesSidesAfterTheDwellAndIgnoresAShortCrossing() {
        NetworkManager network = mock(NetworkManager.class);
        RemoteViewCache<String, Object, Object> cache = mock(RemoteViewCache.class);
        RemoteViewCache.RemoteView<String, Object, Object> view = mock(RemoteViewCache.RemoteView.class);
        UUID portal = UUID.randomUUID();
        when(cache.getOrCreate("peer", portal)).thenReturn(view);
        when(view.hasData()).thenReturn(true);
        when(network.peerSupports("peer", WireCapability.VIEW_DEMAND)).thenReturn(true);
        AtomicLong clock = new AtomicLong(1000L);
        ViewSubscriptionManager<String, Object, Object> subscriptions = new ViewSubscriptionManager<>(network, cache, clock::get);

        subscriptions.touch("peer", portal, seen(ViewSide.FRONT));
        clock.set(1100L);
        subscriptions.touch("peer", portal, seen(ViewSide.BACK));
        clock.set(1400L);
        subscriptions.touch("peer", portal, seen(ViewSide.FRONT));
        for (long time = 1500L; time <= 3200L; time += 100L) {
            clock.set(time);
            subscriptions.touch("peer", portal, seen(ViewSide.FRONT));
        }
        verify(network, times(1)).send(eq("peer"), any());
        for (long time = 3300L; time <= 5000L; time += 100L) {
            clock.set(time);
            subscriptions.touch("peer", portal, seen(ViewSide.BACK));
        }
        ArgumentCaptor<WireMessage> sent = ArgumentCaptor.forClass(WireMessage.class);
        verify(network, times(2)).send(eq("peer"), sent.capture());
        assertEquals(shared(portal, 0, ViewSide.FRONT, 255), sent.getAllValues().get(0));
        assertEquals(shared(portal, 0, ViewSide.BACK, 255), sent.getAllValues().get(1));
    }

    @Test
    void personalViewAsksForTheOneSideItsObserverSees() {
        NetworkManager network = mock(NetworkManager.class);
        RemoteViewCache<String, Object, Object> cache = mock(RemoteViewCache.class);
        UUID portal = UUID.randomUUID();
        UUID player = UUID.randomUUID();
        UUID viewId = ViewSubscriptionManager.personalViewId(portal, player);
        when(cache.getOrCreate("peer", viewId)).thenReturn(mock(RemoteViewCache.RemoteView.class));
        when(network.peerSupports("peer", WireCapability.VIEW_PERSONAL)).thenReturn(true);
        when(network.peerSupports("peer", WireCapability.VIEW_DEMAND)).thenReturn(true);
        ViewSubscriptionManager<String, Object, Object> subscriptions = new ViewSubscriptionManager<>(network, cache, () -> 1000L);

        subscriptions.touchPersonal("peer", portal, player, new ViewSubscriptionManager.Request(5, 0, ViewSide.FRONT));
        verify(network).send("peer", new WireMessage.ViewSubscribePersonal(viewId, portal, player, 0,
            new WireMessage.ViewDemand(ViewSide.FRONT, 255)));
    }

    @Test
    void peerWithoutTheCapabilityNeverReceivesTheDemandBytes() {
        NetworkManager network = mock(NetworkManager.class);
        RemoteViewCache<String, Object, Object> cache = mock(RemoteViewCache.class);
        RemoteViewCache.RemoteView<String, Object, Object> view = mock(RemoteViewCache.RemoteView.class);
        UUID portal = UUID.randomUUID();
        when(cache.getOrCreate("old", portal)).thenReturn(view);
        when(view.hasData()).thenReturn(true);
        AtomicLong clock = new AtomicLong(1000L);
        AtomicReference<Double> pressure = new AtomicReference<>(0.95D);
        ViewSubscriptionManager<String, Object, Object> subscriptions = new ViewSubscriptionManager<>(network, cache, clock::get);
        subscriptions.setMemoryPressure(pressure::get);

        subscriptions.touch("old", portal, seen(ViewSide.BACK));
        clock.set(5000L);
        subscriptions.touch("old", portal, seen(ViewSide.FRONT));
        subscriptions.sweep();
        verify(network, times(1)).send(eq("old"), any());
        verify(network).send("old", new WireMessage.ViewSubscribe(portal, 0, null));
    }

    @Test
    void reachGovernorStepsDownHoldsFloorsAndRecoversWithOneResizePerStep() {
        NetworkManager network = mock(NetworkManager.class);
        RemoteViewCache<String, Object, Object> cache = mock(RemoteViewCache.class);
        RemoteViewCache.RemoteView<String, Object, Object> view = mock(RemoteViewCache.RemoteView.class);
        UUID portal = UUID.randomUUID();
        when(cache.getOrCreate("peer", portal)).thenReturn(view);
        when(view.hasData()).thenReturn(true);
        when(network.peerSupports("peer", WireCapability.VIEW_DEMAND)).thenReturn(true);
        AtomicReference<Double> pressure = new AtomicReference<>(0.0D);
        ViewSubscriptionManager<String, Object, Object> subscriptions = new ViewSubscriptionManager<>(network, cache, () -> 1000L);
        subscriptions.setMemoryPressure(pressure::get);
        ViewSubscriptionManager.Request request = new ViewSubscriptionManager.Request(5, 160, ViewSide.BOTH);

        subscriptions.touch("peer", portal, request);
        subscriptions.sweep();
        verify(network, times(1)).send(eq("peer"), any());

        pressure.set(0.9D);
        subscriptions.sweep();
        assertEquals(0.8D, subscriptions.reachScale(), 1.0E-9D);
        verify(network).send("peer", shared(portal, 128, ViewSide.BOTH, 204));
        subscriptions.touch("peer", portal, request);
        verify(network, times(2)).send(eq("peer"), any());

        pressure.set(0.7D);
        subscriptions.sweep();
        assertEquals(0.8D, subscriptions.reachScale(), 1.0E-9D);
        verify(network, times(2)).send(eq("peer"), any());

        pressure.set(0.99D);
        for (int step = 0; step < 40; step++) {
            subscriptions.sweep();
        }
        assertEquals(ViewSubscriptionManager.MIN_REACH_SCALE, subscriptions.reachScale(), 1.0E-9D);
        verify(network).send("peer", shared(portal, 16, ViewSide.BOTH, 8));
        verify(network, times(17)).send(eq("peer"), any());

        pressure.set(0.1D);
        for (int step = 0; step < 60; step++) {
            subscriptions.sweep();
        }
        assertEquals(1.0D, subscriptions.reachScale(), 1.0E-9D);
        ArgumentCaptor<WireMessage> sent = ArgumentCaptor.forClass(WireMessage.class);
        verify(network, Mockito.atLeast(17)).send(eq("peer"), sent.capture());
        assertEquals(shared(portal, 160, ViewSide.BOTH, 255), sent.getValue());
    }

    @Test
    void servedBoxDropsTerrainOutsideItAndAgainWhenStaleChunksArrive() {
        NetworkManager network = mock(NetworkManager.class);
        RemoteViewCache<String, Object, Object> cache = mock(RemoteViewCache.class);
        RemoteViewCache.RemoteView<String, Object, Object> view = mock(RemoteViewCache.RemoteView.class);
        UUID portal = UUID.randomUUID();
        when(cache.getOrCreate("peer", portal)).thenReturn(view);
        when(cache.get("peer", portal)).thenReturn(view);
        when(view.hasData()).thenReturn(true);
        ViewSubscriptionManager<String, Object, Object> subscriptions = new ViewSubscriptionManager<>(network, cache, () -> 1000L);
        BlockBox keep = BlockBox.spanning(-20, 0, -20, 40, 100, 40);

        subscriptions.onAnchor("peer", new WireMessage.ViewAnchor(portal, true, 0.5D, 64.0D, 0.5D, keep));
        verify(cache, never()).prune(any(), any(), any());

        subscriptions.touch("peer", portal, seen(ViewSide.BOTH));
        subscriptions.onAnchor("peer", new WireMessage.ViewAnchor(portal, true, 0.5D, 64.0D, 0.5D, keep));
        verify(cache, times(1)).prune("peer", portal, keep);

        when(view.getBox()).thenReturn(BlockBox.spanning(-32, 0, -32, 47, 100, 47));
        subscriptions.sweep();
        verify(cache, times(1)).prune("peer", portal, keep);

        when(view.getBox()).thenReturn(BlockBox.spanning(-64, 0, -20, 40, 100, 40));
        subscriptions.sweep();
        verify(cache, times(2)).prune("peer", portal, keep);
    }
}
