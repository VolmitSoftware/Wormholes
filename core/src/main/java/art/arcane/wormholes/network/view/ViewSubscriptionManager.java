package art.arcane.wormholes.network.view;

import art.arcane.wormholes.network.NetworkManager;
import art.arcane.wormholes.network.WireCapability;
import art.arcane.wormholes.network.WireMessage;

import art.arcane.optics.math.BlockBox;

import java.nio.ByteBuffer;
import java.util.Map;
import java.util.UUID;
import java.util.Objects;
import java.util.function.DoubleSupplier;
import java.util.function.LongSupplier;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

public final class ViewSubscriptionManager<B, M, E> {
    private record Key(String peerName, UUID portalId) {
    }

    private record Personal(UUID portalId, UUID playerId) {
    }

    private static final Logger LOG = Logger.getLogger("Wormholes");
    private static final long RESUBSCRIBE_INTERVAL_MILLIS = 5_000L;
    private static final long MISSING_ANCHOR_RETRY_MILLIS = 30_000L;
    private static final long ANCHOR_WAIT_MILLIS = 10_000L;
    /** Personal views cost one stream per viewer, so they stay near the anchor instead of following the client's mesh range. */
    public static final int PERSONAL_MESH_LIMIT = 128;
    /** How long an observer must stay on the other side before a one-sided stream switches or grows. */
    static final long SIDE_DWELL_MILLIS = 1_500L;
    static final double PRESSURE_HIGH = 0.80D;
    static final double PRESSURE_LOW = 0.55D;
    static final double REACH_STEP_DOWN = 0.8D;
    static final double REACH_STEP_UP = 1.1D;
    /** 16 blocks out of the 512 a stream can ask for; per-stream floors keep each view at 16 blocks or more. */
    static final double MIN_REACH_SCALE = 1.0D / 32.0D;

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
    private final Map<Key, SideDemand> sides = new ConcurrentHashMap<>();
    private final Map<Key, WireMessage> lastSent = new ConcurrentHashMap<>();
    private final Map<Key, BlockBox> keepBoxes = new ConcurrentHashMap<>();
    private volatile DoubleSupplier memoryPressure = () -> 0.0D;
    private volatile double reachScale = 1.0D;

    public ViewSubscriptionManager(NetworkManager network, RemoteViewCache<B, M, E> cache, LongSupplier clock) {
        this.clock = Objects.requireNonNull(clock);
        this.network = network;
        this.cache = cache;
    }

    /** Hub terrain memory use, 0.0 empty to 1.0 at the cap; drives the shared reach scale. */
    public void setMemoryPressure(DoubleSupplier memoryPressure) {
        this.memoryPressure = Objects.requireNonNull(memoryPressure);
    }

    /** The share of full reach every stream from this hub currently asks for, in (0, 1]. */
    public double reachScale() {
        return reachScale;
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
        Request bounded = new Request(request.graceSeconds(), Math.min(request.meshDistance(), PERSONAL_MESH_LIMIT), request.side());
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

    /** A personal anchor, or the box a stream now covers; terrain outside that box is dropped. */
    public void onAnchor(String peerName, WireMessage.ViewAnchor anchor) {
        Key key = new Key(peerName, anchor.viewId());
        if (personal.containsKey(key)) {
            WireMessage.ViewAnchor previous = anchors.put(key, anchor);
            if (previous != null && previous.found() && !previous.sameOrigin(anchor)) {
                cache.remove(peerName, anchor.viewId());
            }
        } else if (!subscribed.containsKey(key)) {
            return;
        }
        if (anchor.box() != null) {
            keepBoxes.put(key, anchor.box());
            cache.prune(peerName, anchor.viewId(), anchor.box());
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
        ViewSide side = sideFor(key, request.side(), now);
        RemoteViewCache.RemoteView<B, M, E> view = cache.getOrCreate(peerName, portalId);
        WireMessage subscribe = subscribeMessage(key, owner, distance, side);
        if (owner != null) {
            personal.put(key, owner);
        }
        if (subscribed.putIfAbsent(key, Boolean.TRUE) == null) {
            send(key, subscribe, now);
            return view;
        }
        boolean resized = !subscribe.equals(lastSent.get(key));
        WireMessage.ViewAnchor anchor = owner == null ? null : anchors.get(key);
        long retryMillis = anchor != null && !anchor.found() ? MISSING_ANCHOR_RETRY_MILLIS : RESUBSCRIBE_INTERVAL_MILLIS;
        boolean waiting = !view.hasData() || owner != null && anchor == null;
        if (resized || waiting && now - lastSubscribeMillis.getOrDefault(key, 0L) >= retryMillis) {
            send(key, subscribe, now);
        }
        return view;
    }

    private void send(Key key, WireMessage subscribe, long now) {
        lastSubscribeMillis.put(key, now);
        lastSent.put(key, subscribe);
        network.send(key.peerName(), subscribe);
    }

    private ViewSide sideFor(Key key, ViewSide wanted, long now) {
        if (!network.peerSupports(key.peerName(), WireCapability.VIEW_DEMAND)) {
            return ViewSide.BOTH;
        }
        return sides.computeIfAbsent(key, ignored -> new SideDemand(wanted)).observe(wanted, now);
    }

    private WireMessage subscribeMessage(Key key, Personal owner, int distance, ViewSide side) {
        double scale = reachScale;
        int meshDistance = distance == 0 ? 0
            : Math.max(Math.min(distance, ViewCaptureBounds.MIN_REACH_BLOCKS), (int) Math.round(distance * scale));
        WireMessage.ViewDemand demand = network.peerSupports(key.peerName(), WireCapability.VIEW_DEMAND)
            ? new WireMessage.ViewDemand(side, (int) Math.round(scale * WireMessage.ViewDemand.FULL_REACH))
            : null;
        return owner == null ? new WireMessage.ViewSubscribe(key.portalId(), meshDistance, demand)
            : new WireMessage.ViewSubscribePersonal(key.portalId(), owner.portalId(), owner.playerId(), meshDistance, demand);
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
            sides.remove(key);
            lastSent.remove(key);
            keepBoxes.remove(key);
            if (subscribed.remove(key) != null) {
                network.send(key.peerName(), new WireMessage.ViewUnsubscribe(key.portalId()));
                cache.remove(key.peerName(), key.portalId());
            }
        }
        governReach(now);
        dropTerrainOutsideServedBoxes();
    }

    /**
     * Shrinks every stream from this hub while its terrain store nears the cap, so views get shallower
     * instead of the store refusing chunks, and grows them back once the pressure eases.
     */
    private void governReach(long now) {
        double pressure = memoryPressure.getAsDouble();
        double previous = reachScale;
        double next = previous;
        if (pressure > PRESSURE_HIGH) {
            next = Math.max(MIN_REACH_SCALE, previous * REACH_STEP_DOWN);
        } else if (pressure < PRESSURE_LOW && previous < 1.0D) {
            next = Math.min(1.0D, previous * REACH_STEP_UP);
        }
        if (next == previous) {
            return;
        }
        reachScale = next;
        if (previous >= 1.0D) {
            LOG.info("[view] Remote terrain memory is near its cap; shortening portal view reach until it eases");
        } else if (next >= 1.0D) {
            LOG.info("[view] Remote terrain memory eased; portal view reach is back to full");
        }
        for (Key key : subscribed.keySet()) {
            Integer distance = meshDistances.get(key);
            if (distance == null) {
                continue;
            }
            SideDemand side = sides.get(key);
            WireMessage subscribe = subscribeMessage(key, personal.get(key), distance.intValue(),
                side == null ? ViewSide.BOTH : side.current());
            if (!subscribe.equals(lastSent.get(key))) {
                send(key, subscribe, now);
            }
        }
    }

    /** Chunks from the old box can still arrive after a shrink, so each sweep drops them again. */
    private void dropTerrainOutsideServedBoxes() {
        for (Map.Entry<Key, BlockBox> entry : keepBoxes.entrySet()) {
            Key key = entry.getKey();
            RemoteViewCache.RemoteView<B, M, E> view = cache.get(key.peerName(), key.portalId());
            BlockBox held = view == null ? null : view.getBox();
            if (held != null && !columnsWithin(held, entry.getValue())) {
                cache.prune(key.peerName(), key.portalId(), entry.getValue());
            }
        }
    }

    private static boolean columnsWithin(BlockBox inner, BlockBox outer) {
        return inner.minX() >> 4 >= outer.minX() >> 4 && inner.maxX() >> 4 <= outer.maxX() >> 4
            && inner.minZ() >> 4 >= outer.minZ() >> 4 && inner.maxZ() >> 4 <= outer.maxZ() >> 4;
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
                keepBoxes.remove(key);
            }
        }
    }

    /** Side is the exit half-space this observer sees, or BOTH when the caller cannot tell. */
    public record Request(int graceSeconds, int meshDistance, ViewSide side) {
        public Request {
            side = side == null ? ViewSide.BOTH : side;
        }
    }

    /**
     * The side one stream asks for. It starts on the first observer's side, switches only after the
     * observer has stayed on the other side for the dwell, and grows to BOTH for good once both sides are
     * watched within that window.
     */
    private static final class SideDemand {
        private static final long NEVER = Long.MIN_VALUE;

        private final long[] lastSeen = {NEVER, NEVER};
        private final long[] runStart = {NEVER, NEVER};
        private ViewSide current;

        private SideDemand(ViewSide initial) {
            this.current = initial;
        }

        synchronized ViewSide current() {
            return current;
        }

        synchronized ViewSide observe(ViewSide wanted, long now) {
            if (current == ViewSide.BOTH || wanted == ViewSide.BOTH) {
                current = ViewSide.BOTH;
                return current;
            }
            int index = wanted.ordinal();
            if (lastSeen[index] == NEVER || now - lastSeen[index] > SIDE_DWELL_MILLIS) {
                runStart[index] = now;
            }
            lastSeen[index] = now;
            if (wanted == current || now - runStart[index] < SIDE_DWELL_MILLIS) {
                return current;
            }
            long currentSeen = lastSeen[current.ordinal()];
            current = currentSeen != NEVER && currentSeen >= runStart[index] ? ViewSide.BOTH : wanted;
            return current;
        }
    }

    public record PersonalView<B, M, E>(UUID viewId, RemoteViewCache.RemoteView<B, M, E> view, boolean pending,
                                        double originX, double originY, double originZ) {
    }
}
