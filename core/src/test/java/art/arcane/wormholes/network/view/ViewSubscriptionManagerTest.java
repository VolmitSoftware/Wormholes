package art.arcane.wormholes.network.view;

import art.arcane.wormholes.network.NetworkManager;
import art.arcane.wormholes.network.WireCapability;
import art.arcane.wormholes.network.WireMessage;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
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
        subscriptions.touch("peer", portal, new ViewSubscriptionManager.Request(5, 0));
        subscriptions.touch("peer", portal, new ViewSubscriptionManager.Request(5, 160));
        clock.addAndGet(4000L);
        subscriptions.touch("peer", portal, new ViewSubscriptionManager.Request(5, 64));
        verify(network, times(2)).send(eq("peer"), any());
        clock.addAndGet(1100L);
        subscriptions.touch("peer", portal, new ViewSubscriptionManager.Request(5, 64));
        ArgumentCaptor<WireMessage> sent = ArgumentCaptor.forClass(WireMessage.class);
        verify(network, times(3)).send(eq("peer"), sent.capture());
        assertEquals(new WireMessage.ViewSubscribe(portal, 0), sent.getAllValues().get(0));
        assertEquals(new WireMessage.ViewSubscribe(portal, 160), sent.getAllValues().get(1));
        assertEquals(new WireMessage.ViewSubscribe(portal, 64), sent.getAllValues().get(2));
        clock.addAndGet(5100L);
        subscriptions.sweep();
        verify(network).send("peer", new WireMessage.ViewUnsubscribe(portal));
        verify(cache).remove("peer", portal);
        subscriptions.touch("peer", portal, new ViewSubscriptionManager.Request(5, 0));
        verify(network, times(2)).send("peer", new WireMessage.ViewSubscribe(portal, 0));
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
        ViewSubscriptionManager.Request request = new ViewSubscriptionManager.Request(5, 400);

        assertTrue(subscriptions.touchPersonal("peer", portal, player, request).pending());
        verify(network).send("peer", new WireMessage.ViewSubscribePersonal(viewId, portal, player,
            ViewSubscriptionManager.PERSONAL_MESH_LIMIT));
        assertNull(subscriptions.touchPersonal("old-peer", portal, player, request));

        subscriptions.onAnchor("peer", new WireMessage.ViewAnchor(viewId, true, 10.5D, 70.0D, -4.5D));
        ViewSubscriptionManager.PersonalView<String, Object, Object> personal = subscriptions.touchPersonal("peer", portal, player, request);
        assertFalse(personal.pending());
        assertEquals(viewId, personal.viewId());
        assertSame(view, personal.view());
        assertEquals(70.0D, personal.originY());
        assertNotEquals(viewId, ViewSubscriptionManager.personalViewId(portal, UUID.randomUUID()));

        subscriptions.onAnchor("peer", new WireMessage.ViewAnchor(viewId, true, 90.5D, 64.0D, 12.5D));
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
        ViewSubscriptionManager.Request request = new ViewSubscriptionManager.Request(60, 0);

        subscriptions.touchPersonal("peer", portal, player, request);
        subscriptions.onAnchor("peer", WireMessage.ViewAnchor.missing(viewId));
        clock.addAndGet(6000L);
        assertNull(subscriptions.touchPersonal("peer", portal, player, request));
        verify(network, times(1)).send(eq("peer"), any());
        clock.addAndGet(30_000L);
        assertNull(subscriptions.touchPersonal("peer", portal, player, request));
        verify(network, times(2)).send(eq("peer"), any());
    }
}
