package art.arcane.wormholes.modded.seamless;

import art.arcane.optics.math.CellKeys;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.plate.ChunkLease;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;

import java.util.Arrays;
import java.util.Objects;
import java.util.UUID;
import java.util.function.LongPredicate;

public final class RemoteRoute {
    private static final int DIRTY_VIEWER_INTERVAL_TICKS = 2;

    private final UUID playerId;
    private final UUID sourceId;
    private final UUID destinationId;
    private final ServerLevel level;
    private Vec3d anchor;
    private final RouteStream stream;
    private final IntOpenHashSet paired = new IntOpenHashSet();
    private Long2ObjectOpenHashMap<ChunkLease> leases = new Long2ObjectOpenHashMap<>();
    private RouteWindow leasedWindow;
    private int leaseCursor;
    private int handle;
    private int sequence;
    private boolean opened;
    private boolean closed;
    private boolean viewersDirty = true;
    private long viewersTick = Long.MIN_VALUE / 2;
    private long lingerUntil = Long.MAX_VALUE;
    private long arrival;
    private boolean arrivalHeld;
    private RemoteViewerConnection viewer;

    public RemoteRoute(Key key, ServerLevel level, Vec3d anchor, RouteWindow window, int handle) {
        Objects.requireNonNull(key, "key");
        this.playerId = key.player();
        this.sourceId = key.source();
        this.destinationId = key.destination();
        this.level = level;
        this.anchor = Objects.requireNonNull(anchor, "anchor");
        this.stream = new RouteStream(window);
        this.handle = handle;
    }

    public UUID playerId() {
        return playerId;
    }

    public UUID sourceId() {
        return sourceId;
    }

    public UUID destinationId() {
        return destinationId;
    }

    public Key key() {
        return new Key(playerId, sourceId, destinationId);
    }

    public ServerLevel level() {
        return level;
    }

    public Vec3d anchor() {
        return anchor;
    }

    void anchor(Vec3d position) {
        if (!anchor.equals(position)) {
            anchor = Objects.requireNonNull(position);
            viewersDirty();
        }
    }

    public RouteStream stream() {
        return stream;
    }

    public RouteWindow window() {
        return stream.window();
    }

    public int handle() {
        return handle;
    }

    public void handle(int next) {
        handle = next;
    }

    public boolean resident() {
        return handle > 0;
    }

    public int nextSequence() {
        int current = sequence;
        sequence = (sequence + 1) & Integer.MAX_VALUE;
        return current;
    }

    public int lastSequence() {
        return (sequence - 1) & Integer.MAX_VALUE;
    }

    public boolean opened() {
        return opened;
    }

    public void opened(boolean value) {
        opened = value;
    }

    public boolean closed() {
        return closed;
    }

    public void close() {
        closed = true;
        for (ChunkLease lease : leases.values()) {
            lease.close();
        }
        leases.clear();
        paired.clear();
        stream.clear();
    }

    public IntOpenHashSet paired() {
        return paired;
    }

    public Long2ObjectOpenHashMap<ChunkLease> leases() {
        return leases;
    }

    /** Adopt only transmitted columns. Return Optics lease keys for the ones inside the new window. */
    long[] adoptColumns(HeldChunks.Departure departed, LongPredicate tracked, long tick) {
        long[] keys = new long[departed.sent().size()];
        int count = 0;
        LongIterator sent = departed.sent().iterator();
        while (sent.hasNext()) {
            long key = sent.nextLong();
            if (!tracked.test(key)) {
                continue;
            }
            stream.adopt(key, tick);
            if (departed.refresh().contains(key)) {
                stream.changed(key);
            }
            if (window().contains(key)) {
                keys[count++] = CellKeys.chunkKey(ChunkPos.getX(key), ChunkPos.getZ(key));
            }
        }
        return count == keys.length ? keys : Arrays.copyOf(keys, count);
    }

    // Leases inside an unchanged window are never released individually.
    int leaseStart(RouteWindow window) {
        return leasedWindow == window ? leaseCursor : 0;
    }

    void leasedThrough(RouteWindow window, int index) {
        leasedWindow = window;
        leaseCursor = index;
    }

    /** Hands the route's leases to the caller, leaving the route with none. */
    public Long2ObjectOpenHashMap<ChunkLease> takeLeases() {
        Long2ObjectOpenHashMap<ChunkLease> taken = leases;
        leases = new Long2ObjectOpenHashMap<>();
        leasedThrough(null, 0);
        return taken;
    }

    public boolean viewersDue(long tick, int interval) {
        return tick - viewersTick >= (viewersDirty ? DIRTY_VIEWER_INTERVAL_TICKS : interval);
    }

    public void viewersEvaluated(long tick) {
        viewersDirty = false;
        viewersTick = tick;
    }

    public void viewersDirty() {
        viewersDirty = true;
    }

    public long lingerUntil() {
        return lingerUntil;
    }

    public void lingerUntil(long tick) {
        lingerUntil = tick;
    }

    /** The column whose arrival ticket this route holds. */
    public long arrival() {
        return arrival;
    }

    public boolean holdsArrival() {
        return arrivalHeld;
    }

    public void arrivalHeld(long column) {
        arrival = column;
        arrivalHeld = true;
    }

    public void arrivalReleased() {
        arrivalHeld = false;
    }

    public RemoteViewerConnection viewer() {
        return viewer;
    }

    public void viewer(RemoteViewerConnection connection) {
        viewer = connection;
    }

    public record Key(UUID player, UUID source, UUID destination) {
        public Key {
            Objects.requireNonNull(player, "player");
            Objects.requireNonNull(source, "source");
            Objects.requireNonNull(destination, "destination");
        }
    }
}
