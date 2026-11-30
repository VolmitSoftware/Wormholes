package art.arcane.wormholes.network.view;

import art.arcane.wormholes.network.NetworkManager;
import art.arcane.wormholes.network.WireCapability;
import art.arcane.wormholes.network.WireMessage;

import java.nio.ByteBuffer;
import java.util.Map;
import java.util.UUID;
import java.util.Objects;
import java.util.function.LongSupplier;
import java.util.concurrent.ConcurrentHashMap;

public final class ViewSubscriptionManager<B, M, E> {
    private record Key(String peerName, UUID portalId) {
    }

    private record Personal(UUID portalId, UUID playerId) {
    }

    private static final long RESUBSCRIBE_INTERVAL_MILLIS = 5_000L;
    private static final long MISSING_ANCHOR_RETRY_MILLIS = 30_000L;
    private static final long ANCHOR_WAIT_MILLIS = 10_000L;
    /** Personal views cost one stream per viewer, so they stay near the anchor instead of following the client's mesh range. */
    public static final int PERSONAL_MESH_LIMIT = 128;

    private final LongSupplier clock;
    private final NetworkManager network;
    private final RemoteViewCache<B, M, E> cache;
    private final Map<Key, Long> lastTouchMillis = new ConcurrentHashMap<>();
    private final Map<Key, Long> lastSubscribeMillis = new ConcurrentHashMap<>();
    private final Map<Key, Long> unsubscribeGraceMillis = new ConcurrentHashMap<>();
    private final Map<Key, Long> meshTouchMillis = new ConcurrentHashMap<>();
    private final Map<Key, Integer> meshDistances = new ConcurrentHashMap<>();
    private final Map<Key, Boolean> subscribed = new ConcurrentHashMap<>();
    private final Map<Key, Personal> personal = new ConcurrentHashMap<>();
    private final Map<Key, WireMessage.ViewAnchor> anchors = new ConcurrentHashMap<>();
    private final Map<Key, Long> anchorRequestedMillis = new ConcurrentHashMap<>();

    public ViewSubscriptionManager(NetworkManager network, RemoteViewCache<B, M, E> cache, LongSupplier clock) {
        this.clock = Objects.requireNonNull(clock);
        this.network = network;
        this.cache = cache;
    }

    public static UUID personalViewId(UUID portalId, UUID playerId) {
        ByteBuffer bytes = ByteBuffer.allocate(32);
        bytes.putLong(portalId.getMostSignificantBits()).putLong(portalId.getLeastSignificantBits());
        bytes.putLong(playerId.getMostSignificantBits()).putLong(playerId.getLeastSignificantBits());
        return UUID.nameUUIDFromBytes(bytes.array());
    }

    public RemoteViewCache.RemoteView<B, M, E> touch(String peerName, UUID portalId, Request request) {
        return touch(new Key(peerName, portalId), request, null);
    }

    /**
     * The peer's view around one player's last location there. Null means there is none to show (the peer
     * cannot serve one, has never seen the player, or did not answer) and the caller shows the portal view.
     * A pending result means the anchor is still on its way, so the caller waits instead of opening the
     * shared stream for a few ticks.
     */
    public PersonalView<B, M, E> touchPersonal(String peerName, UUID portalId, UUID playerId, Request request) {
        if (!network.peerSupports(peerName, WireCapability.VIEW_PERSONAL)) {
            return null;
        }
        Key key = new Key(peerName, personalViewId(portalId, playerId));
        Request bounded = new Request(request.graceSeconds(), Math.min(request.meshDistance(), PERSONAL_MESH_LIMIT));
        RemoteViewCache.RemoteView<B, M, E> view = touch(key, bounded, new Personal(portalId, playerId));
        WireMessage.ViewAnchor anchor = anchors.get(key);
        if (anchor == null) {
            long now = clock.getAsLong();
            Long requested = anchorRequestedMillis.putIfAbsent(key, now);
            return requested != null && now - requested.longValue() >= ANCHOR_WAIT_MILLIS ? null
                : new PersonalView<>(key.portalId(), view, true, 0.0D, 0.0D, 0.0D);
        }
        return anchor.found() ? new PersonalView<>(key.portalId(), view, false, anchor.originX(), anchor.originY(), anchor.originZ()) : null;
    }

    public void onAnchor(String peerName, WireMessage.ViewAnchor anchor) {
        Key key = new Key(peerName, anchor.viewId());
        if (!personal.containsKey(key)) {
            return;
        }
        WireMessage.ViewAnchor previous = anchors.put(key, anchor);
        if (previous != null && previous.found() && !previous.equals(anchor)) {
            cache.remove(peerName, anchor.viewId());
        }
    }

    private RemoteViewCache.RemoteView<B, M, E> touch(Key key, Request request, Personal owner) {
        String peerName = key.peerName();
        UUID portalId = key.portalId();
        long now = clock.getAsLong();
        lastTouchMillis.put(key, now);
        unsubscribeGraceMillis.put(key, Long.valueOf(Math.max(5, request.graceSeconds()) * 1000L));
        int distance = Math.clamp(request.meshDistance(), 0, 512);
        Integer previousDistance = meshDistances.get(key);
        if (previousDistance != null && distance < previousDistance.intValue()
            && now - meshTouchMillis.getOrDefault(key, 0L) < Math.max(5, request.graceSeconds()) * 1000L) {
            distance = previousDistance.intValue();
        } else {
            meshTouchMillis.put(key, now);
        }
        meshDistances.put(key, distance);
        boolean resized = previousDistance != null && distance != previousDistance.intValue();
        RemoteViewCache.RemoteView<B, M, E> view = cache.getOrCreate(peerName, portalId);
        WireMessage subscribe = owner == null ? new WireMessage.ViewSubscribe(portalId, distance)
            : new WireMessage.ViewSubscribePersonal(portalId, owner.portalId(), owner.playerId(), distance);
        if (owner != null) {
            personal.put(key, owner);
        }
        if (subscribed.putIfAbsent(key, Boolean.TRUE) == null) {
            lastSubscribeMillis.put(key, now);
            network.send(peerName, subscribe);
            return view;
        }
        WireMessage.ViewAnchor anchor = owner == null ? null : anchors.get(key);
        long retryMillis = anchor != null && !anchor.found() ? MISSING_ANCHOR_RETRY_MILLIS : RESUBSCRIBE_INTERVAL_MILLIS;
        boolean waiting = !view.hasData() || owner != null && anchor == null;
        if (resized || waiting && now - lastSubscribeMillis.getOrDefault(key, 0L) >= retryMillis) {
            lastSubscribeMillis.put(key, now);
            network.send(peerName, subscribe);
        }
        return view;
    }

    public void sweep() {
        long now = clock.getAsLong();
        for (Map.Entry<Key, Long> entry : lastTouchMillis.entrySet()) {
            Key key = entry.getKey();
            long graceMillis = unsubscribeGraceMillis.getOrDefault(key, Long.valueOf(30_000L)).longValue();
            if (now - entry.getValue() < graceMillis) {
                continue;
            }
            lastTouchMillis.remove(key, entry.getValue());
            lastSubscribeMillis.remove(key);
            unsubscribeGraceMillis.remove(key);
            meshDistances.remove(key);
            meshTouchMillis.remove(key);
            personal.remove(key);
            anchors.remove(key);
            anchorRequestedMillis.remove(key);
            if (subscribed.remove(key) != null) {
                network.send(key.peerName(), new WireMessage.ViewUnsubscribe(key.portalId()));
                cache.remove(key.peerName(), key.portalId());
            }
        }
    }

    public void onPeerStateChanged(String peerName, boolean ready) {
        if (ready) {
            return;
        }
        for (Key key : subscribed.keySet()) {
            if (key.peerName().equals(peerName)) {
                subscribed.remove(key);
                anchors.remove(key);
                anchorRequestedMillis.remove(key);
            }
        }
    }

    public record Request(int graceSeconds, int meshDistance) {
    }

    public record PersonalView<B, M, E>(UUID viewId, RemoteViewCache.RemoteView<B, M, E> view, boolean pending,
                                        double originX, double originY, double originZ) {
    }
}
