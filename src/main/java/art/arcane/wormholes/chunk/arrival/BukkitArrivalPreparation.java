package art.arcane.wormholes.chunk.arrival;

import art.arcane.optics.math.CellKeys;
import art.arcane.optics.plate.ChunkLease;
import art.arcane.optics.view.WorldChangeFilter;
import art.arcane.optics.view.WorldChangeTracker;
import art.arcane.volmlib.nativelib.NativeAdapters;
import art.arcane.volmlib.nativelib.chunk.ChunkPacketAccess;
import art.arcane.volmlib.nativelib.chunk.ChunkPacketSnapshot;
import art.arcane.volmlib.nativelib.chunk.ChunkPosition;
import art.arcane.volmlib.nativelib.chunk.ChunkWorldContext;
import art.arcane.volmlib.util.scheduling.FoliaScheduler;
import art.arcane.wormholes.Wormholes;
import art.arcane.wormholes.chunk.BukkitChunkLeaseProvider;
import art.arcane.wormholes.chunk.presend.ChunkPreSendSettings;
import art.arcane.wormholes.network.client.ArrivalMessage;
import art.arcane.wormholes.network.client.ArrivalPreparedState;
import art.arcane.wormholes.network.client.TravelMessage;
import art.arcane.wormholes.render.clientview.BukkitClientView;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.logging.Level;

public final class BukkitArrivalPreparation {
    private static final int RADIUS = 2;
    private static final int LIFETIME_TICKS = 100;
    private static final int WAIT_TICKS = 10;
    private static final int MAX_DESTINATIONS = 32;
    private static final int BYTES_PER_TICK = 192 * 1024;
    private static final int BASE_BYTES_PER_TICK = 1024 * 1024;
    private static final int MAX_BYTES_PER_TICK = 8 * 1024 * 1024;
    private static final long TICK_NANOS = 50_000_000L;
    private static final long SNAPSHOT_BYTES = 8L * 1024 * 1024;
    private static final long GLOBAL_BYTES = 64L * 1024 * 1024;
    private static volatile BukkitArrivalPreparation active;

    private final LongSupplier nanos;
    private final Plugin plugin;
    private final BukkitClientView views;
    private final ChunkPacketAccess packets;
    private final ConcurrentHashMap<UUID, Stage> stages = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Long> rejectedUntil = new ConcurrentHashMap<>();
    private final Map<Destination, Snapshot> snapshots = new HashMap<>();
    private int openSnapshots;
    private long retainedBytes;
    private boolean capturing;
    private long captureWindow;
    private long captureNanos;
    private long sendWindow = Long.MIN_VALUE;
    private int sentBytes;
    private long sendNanos;
    private volatile boolean stopping;

    private BukkitArrivalPreparation(Plugin plugin, BukkitClientView views, ChunkPacketAccess packets, LongSupplier nanos) {
        this.nanos = nanos;
        this.plugin = plugin;
        this.views = views;
        this.packets = packets;
    }

    public static void install(Plugin plugin, BukkitClientView views) {
        install(plugin, views, System::nanoTime);
    }

    static void install(Plugin plugin, BukkitClientView views, LongSupplier nanos) {
        shutdown();
        Optional<ChunkPacketAccess> packets = NativeAdapters.find(ChunkPacketAccess.class);
        if (packets.isPresent() && packets.get().snapshotSupported()) {
            active = new BukkitArrivalPreparation(plugin, views, packets.get(), nanos);
        }
    }

    public static void shutdown() {
        BukkitArrivalPreparation service = active;
        active = null;
        if (service != null) {
            List<Stage> readers;
            synchronized (service) {
                service.stopping = true;
                readers = List.copyOf(service.stages.values());
                service.stages.clear();
            }
            for (Stage stage : readers) service.release(stage);
            service.rejectedUntil.clear();
        }
    }

    public static void prepare(Player player, Location destination) {
        BukkitArrivalPreparation service = active;
        if (service == null || player == null || destination == null || destination.getWorld() == null) {
            return;
        }
        Location target = destination.clone();
        service.onPlayer(player, () -> service.begin(player, target, false), () -> { });
    }

    public static boolean claimed(Player player) {
        BukkitArrivalPreparation service = active;
        Stage stage = service == null || player == null ? null : service.stages.get(player.getUniqueId());
        return stage != null && stage.player == player && stage.claimed && !stage.closed.get() && System.currentTimeMillis() < stage.deadline;
    }

    public static Attempt claimForTeleport(Player player, Location destination) {
        BukkitArrivalPreparation service = active;
        if (service == null || player == null || destination == null || destination.getWorld() == null) {
            return Attempt.EMPTY;
        }
        Stage stage = service.stages.get(player.getUniqueId());
        if (stage == null || player != stage.player) {
            return Attempt.EMPTY;
        }
        if (service.stopping || !player.isOnline() || !service.views.arrivalReceiver(player) || service.transformersPresent()
            || !ChunkPreSendSettings.active().usable() || stage.closed.get() || !stage.matches(destination)
            || stage.state == null || !stage.state.renderReady(System.currentTimeMillis()) || service.dirty(stage)) {
            service.cancel(stage);
            return Attempt.EMPTY;
        }
        stage.claimed = true;
        return new Attempt(service, stage, destination.clone());
    }

    public static void prepareForTeleport(Player player, Location destination, Consumer<Attempt> continuation, Runnable retired) {
        BukkitArrivalPreparation service = active;
        if (service == null || player == null || destination == null || destination.getWorld() == null) {
            continuation.accept(Attempt.EMPTY);
            return;
        }
        service.begin(player, destination.clone(), true);
        Stage stage = service.stages.get(player.getUniqueId());
        if (stage == null || stage.player != player || !stage.matches(destination) || !stage.claimed) {
            continuation.accept(Attempt.EMPTY);
            return;
        }
        Attempt attempt = new Attempt(service, stage, destination.clone());
        attempt.departureWorld = player.getWorld();
        attempt.await(continuation, retired, WAIT_TICKS);
    }

    /** A late close from a previous login must not invalidate the replacement session. */
    public static void disconnected(Player player) {
        BukkitArrivalPreparation service = active;
        if (service == null || player == null) return;
        UUID id = player.getUniqueId();
        Stage stage = service.stages.get(id);
        if (stage != null && stage.player != player) return;
        if (stage != null) service.forget(stage);
        service.rejectedUntil.remove(id);
    }

    public static void disconnected(UUID playerId) {
        BukkitArrivalPreparation service = active;
        if (service != null) {
            service.forget(playerId);
            service.rejectedUntil.remove(playerId);
        }
    }

    public static void receive(Player player, ArrivalMessage.Ready ready) {
        BukkitArrivalPreparation service = active;
        if (service == null || player == null) {
            return;
        }
        service.onPlayer(player, () -> {
            Stage stage = service.stages.get(player.getUniqueId());
            if (stage == null || stage.player != player || stage.state == null || stage.closed.get()
                || !stage.token.equals(ready.token()) || ready.revision() != 1) {
                return;
            }
            stage.state.ready(ready);
            if (ready.readiness() == ArrivalMessage.Readiness.REJECTED) {
                service.rejectedUntil.put(player.getUniqueId(), System.currentTimeMillis() + 5000);
                service.cancel(stage);
            }
        }, () -> { });
    }

    private void begin(Player player, Location destination, boolean claimed) {
        UUID id = player.getUniqueId();
        Stage existing = stages.get(id);
        if (stopping || !ChunkPreSendSettings.active().usable() || !player.isOnline() || !views.arrivalReceiver(player)
            || rejectedUntil.getOrDefault(id, 0L) > System.currentTimeMillis() || !validTarget(destination) || transformersPresent()) {
            if (existing != null && existing.player == player) cancel(existing);
            return;
        }
        if (existing != null && existing.player == player && existing.claimed && !claimed && !existing.closed.get()
            && System.currentTimeMillis() < existing.deadline) {
            return;
        }
        if (existing != null && existing.player == player && existing.matches(destination) && !existing.closed.get()
            && System.currentTimeMillis() < existing.deadline && !dirty(existing)) {
            existing.claimed |= claimed;
            return;
        }
        if (existing != null) cancel(existing);
        World world = destination.getWorld();
        Stage stage = attach(player, id, destination, world, world.getUID(), claimed);
        if (stage == null) {
            return;
        }
        if (stopping) {
            forget(stage);
            return;
        }
        if (!FoliaScheduler.runEntity(plugin, player, () -> cancel(stage), stage.lifetimeTicks(),
            () -> forget(stage))) {
            forget(stage);
            return;
        }
        deliver(stage);
    }

    private boolean transformersPresent() {
        for (Plugin installed : plugin.getServer().getPluginManager().getPlugins()) {
            if (installed == plugin || !installed.isEnabled()) {
                continue;
            }
            String name = installed.getName();
            if (name.equalsIgnoreCase("ProtocolLib") || name.equalsIgnoreCase("Orebfuscator")
                || installed.getDescription().getDepend().stream().anyMatch(value -> value.equalsIgnoreCase("packetevents"))
                || installed.getDescription().getSoftDepend().stream().anyMatch(value -> value.equalsIgnoreCase("packetevents"))) {
                return true;
            }
        }
        return false;
    }

    // A snapshot owns terrain and leases. Delivery progress and pose belong to the individual player.
    private synchronized Stage attach(Player player, UUID id, Location target, World world, UUID worldId, boolean claimed) {
        WorldChangeTracker tracker = Wormholes.projectionChangeTracker;
        if (stopping || tracker == null || stages.containsKey(id)) {
            return null;
        }
        Destination key = new Destination(worldId, target.getBlockX() >> 4, target.getBlockZ() >> 4);
        Snapshot snapshot = snapshots.get(key);
        long now = System.currentTimeMillis();
        if (snapshot == null || snapshot.world != world || snapshot.dirty(now)) {
            if (openSnapshots >= MAX_DESTINATIONS) {
                return null;
            }
            snapshot = new Snapshot(key, world, tracker, now);
            snapshots.put(key, snapshot);
            openSnapshots++;
        }
        Stage stage = new Stage(player, id, target, snapshot, claimed, now);
        snapshot.readers.add(stage);
        stages.put(id, stage);
        return stage;
    }

    /** Called on the reader's entity thread. A slow reader never blocks another reader's next capture. */
    private void deliver(Stage stage) {
        Snapshot snapshot = stage.snapshot;
        while (stage.index < snapshot.positions.size()) {
            if (stage.closed.get() || stopping) {
                return;
            }
            if (!ChunkPreSendSettings.active().usable() || !stage.player.isOnline()
                || !views.arrivalReceiver(stage.player) || dirty(stage)) {
                cancel(stage);
                return;
            }
            ChunkPosition position = snapshot.positions.get(stage.index);
            Column payload;
            synchronized (this) {
                if (stage.closed.get() || snapshot.closed) {
                    return;
                }
                payload = snapshot.chunks[stage.index];
                if (payload == null) {
                    snapshot.waiting.add(stage);
                    if (snapshot.loading) {
                        return;
                    }
                    snapshot.loading = true;
                }
            }
            if (payload == null) {
                load(snapshot, position);
                return;
            }
            if (stage.state == null && !prepareReader(stage)) {
                cancel(stage);
                return;
            }
            if (!sendColumn(stage, position, payload)) return;
            stage.state.sent(position.x(), position.z());
            stage.fragment = 0;
            stage.index++;
        }
    }

    private boolean sendColumn(Stage stage, ChunkPosition position, Column payload) {
        while (stage.fragment < payload.fragments.length) {
            byte[] fragment = payload.fragments[stage.fragment];
            long started = nanos.getAsLong();
            if (!claimSend(stage, started, fragment.length)) {
                if (stage.closed.get()) return false;
                if (!FoliaScheduler.runEntity(plugin, stage.player, () -> resume(stage), 1L, () -> forget(stage))) {
                    forget(stage);
                }
                return false;
            }
            ArrivalMessage.Chunk message = new ArrivalMessage.Chunk(stage.token, 1, position.x(), position.z(),
                stage.fragment, payload.fragments.length, payload.length, fragment);
            boolean sent = views.sendArrival(stage.player, message);
            finishSend(started);
            if (!sent || stage.closed.get()) {
                cancel(stage);
                return false;
            }
            stage.fragment++;
        }
        return true;
    }

    private void resume(Stage stage) {
        if (stage.closed.get()) return;
        if (transformersPresent()) {
            cancel(stage);
            return;
        }
        deliver(stage);
    }

    private boolean prepareReader(Stage stage) {
        Snapshot snapshot = stage.snapshot;
        ChunkWorldContext context = snapshot.context;
        ArrivalMessage.Prepare prepare = new ArrivalMessage.Prepare(stage.token, 1, snapshot.key.worldId(), snapshot.travelWorld,
            pose(stage.destination), RADIUS, snapshot.fingerprint, context.gameTime(), context.clockTime(), context.rain(),
            context.thunder(), stage.lifetimeTicks());
        stage.state = new ArrivalPreparedState(prepare, stage.created);
        return views.sendArrival(stage.player, prepare);
    }

    private void load(Snapshot snapshot, ChunkPosition position) {
        ChunkLease lease;
        try {
            lease = retainRing(snapshot, position);
        } catch (RuntimeException failure) {
            fail(snapshot, failure, false);
            return;
        }
        if (lease == null) return;
        lease.ready().whenComplete((loaded, failure) -> {
            if (snapshot.closed) {
                return;
            }
            if (failure != null || !Boolean.TRUE.equals(loaded)) {
                fail(snapshot, failure, false);
            } else if (FoliaScheduler.isOwnedByCurrentRegion(snapshot.world, position.x(), position.z())) {
                capture(snapshot, position);
            } else {
                scheduleCapture(snapshot, position);
            }
        });
    }

    // Verify the centre first, then start each ring together. Captures still follow distance order
    // and share the time budget, even if the far side of a ring completes first on another region.
    private ChunkLease retainRing(Snapshot snapshot, ChunkPosition position) {
        int index;
        synchronized (this) {
            if (snapshot.closed) return null;
            index = snapshot.captured;
            if (index < snapshot.leases.size()) return snapshot.leases.get(index);
        }
        var registry = BukkitChunkLeaseProvider.registry();
        ChunkLease[] ring;
        if (index == 0) {
            ring = new ChunkLease[]{registry.retain(snapshot.world, snapshot.key.worldId(), position.x(), position.z())};
        } else {
            int radius = snapshot.radius(position);
            long[] keys = new long[8 * radius];
            for (int i = 0; i < keys.length; i++) {
                ChunkPosition column = snapshot.positions.get(index + i);
                keys[i] = CellKeys.chunkKey(column.x(), column.z());
            }
            ring = registry.retain(snapshot.world, snapshot.key.worldId(), keys);
        }
        synchronized (this) {
            if (!snapshot.closed) {
                snapshot.leases.addAll(Arrays.asList(ring));
                return ring[0];
            }
        }
        for (ChunkLease lease : ring) lease.close();
        return null;
    }

    private void scheduleCapture(Snapshot snapshot, ChunkPosition position) {
        if (!FoliaScheduler.runRegion(plugin, snapshot.world, position.x(), position.z(), () -> capture(snapshot, position), 1L)) {
            fail(snapshot, null, false);
        }
    }

    private void capture(Snapshot snapshot, ChunkPosition position) {
        if (snapshot.closed || stopping) {
            return;
        }
        if (!ChunkPreSendSettings.active().usable() || snapshot.dirty(System.currentTimeMillis()) || transformersPresent()) {
            fail(snapshot, null, false);
            return;
        }
        if (!claimCapture()) {
            scheduleCapture(snapshot, position);
            return;
        }
        long started = nanos.getAsLong();
        Column payload;
        try {
            if (snapshot.context == null) {
                snapshot.context = packets.context(snapshot.world).orElse(null);
                snapshot.fingerprint = packets.registryFingerprint(snapshot.world).orElse(null);
                if (snapshot.context == null || snapshot.fingerprint == null || !snapshot.fingerprint.matches("[0-9a-f]{64}")) {
                    fail(snapshot, null, true);
                    return;
                }
                ChunkWorldContext context = snapshot.context;
                snapshot.travelWorld = new TravelMessage.TravelWorld(context.dimension(), context.dimensionType(), context.seed(),
                    context.debug(), context.flat(), context.seaLevel(), context.minY(), context.height());
            }
            ChunkPacketSnapshot chunk = packets.snapshot(snapshot.world, position).orElse(null);
            if (chunk == null || !position.equals(chunk.position())) {
                fail(snapshot, null, true);
                return;
            }
            payload = Column.split(chunk.payload());
        } catch (RuntimeException failure) {
            fail(snapshot, failure, false);
            return;
        } finally {
            finishCapture(nanos.getAsLong() - started);
        }

        List<Stage> waiting = null;
        synchronized (this) {
            if (snapshot.closed) {
                return;
            }
            if (snapshot.bytes + payload.length <= SNAPSHOT_BYTES && retainedBytes + payload.length <= GLOBAL_BYTES) {
                snapshot.chunks[snapshot.captured++] = payload;
                snapshot.bytes += payload.length;
                retainedBytes += payload.length;
                snapshot.loading = false;
                waiting = List.copyOf(snapshot.waiting);
                snapshot.waiting.clear();
            }
        }
        if (waiting == null) {
            fail(snapshot, null, false);
            return;
        }
        // Never invoke region schedulers or a player's packet sink while holding the snapshot lock.
        for (Stage stage : waiting) {
            if (!stage.closed.get() && !onPlayer(stage.player, () -> deliver(stage), () -> forget(stage))) {
                forget(stage);
            }
        }
    }

    private void commit(Stage stage, Location destination) {
        if (stages.get(stage.playerId) != stage || stage.closed.get()) {
            return;
        }
        World world = destination.getWorld();
        if (!ChunkPreSendSettings.active().usable() || world == null || !stage.matches(destination) || !stage.player.isOnline() || !views.arrivalReceiver(stage.player)
            || transformersPresent() || stage.state == null || !stage.state.commit(world.getUID(), pose(destination),
            System.currentTimeMillis(), dirty(stage)) || !views.sendArrival(stage.player,
            new ArrivalMessage.Commit(stage.token, 1, pose(destination)))) {
            cancel(stage);
        }
    }

    private boolean dirty(Stage stage) {
        return stage.snapshot.dirty(System.currentTimeMillis());
    }

    private synchronized boolean claimCapture() {
        long window = nanos.getAsLong() / TICK_NANOS;
        if (window != captureWindow) {
            captureWindow = window;
            captureNanos = 0;
        }
        if (capturing || captureNanos >= ChunkPreSendSettings.active().budgetNanos()) {
            return false;
        }
        capturing = true;
        return true;
    }

    // Allow two full fragments per viewer for a crowd only while the packet sink is keeping up.
    // Stop at the configured CPU budget even if spare bandwidth remains. Each viewer resumes independently.
    private synchronized boolean claimSend(Stage stage, long started, int bytes) {
        long window = started / TICK_NANOS;
        // A Folia reader may have sampled the clock just before another region began the next tick.
        if (window < sendWindow || stage.closed.get()) return false;
        if (window != sendWindow) {
            sendWindow = window;
            sentBytes = 0;
            sendNanos = 0;
        }
        if (stage.sendWindow != window) {
            stage.sendWindow = window;
            stage.sentBytes = 0;
        }
        int readers = Math.max(1, stages.size());
        int share = Math.max(2 * ArrivalMessage.FRAGMENT_BYTES, BASE_BYTES_PER_TICK / readers);
        long limit = Math.min(MAX_BYTES_PER_TICK, Math.max(BASE_BYTES_PER_TICK, (long) readers * share));
        if (sendNanos >= ChunkPreSendSettings.active().budgetNanos()
            || sentBytes + bytes > limit || stage.sentBytes + bytes > Math.min(share, BYTES_PER_TICK)) {
            return false;
        }
        sentBytes += bytes;
        stage.sentBytes += bytes;
        return true;
    }

    private synchronized void finishSend(long started) {
        if (sendWindow == started / TICK_NANOS) sendNanos += nanos.getAsLong() - started;
    }

    private synchronized void finishCapture(long nanos) {
        capturing = false;
        captureNanos += nanos;
    }

    private boolean onPlayer(Player player, Runnable task, Runnable retired) {
        if (FoliaScheduler.isOwnedByCurrentRegion(player)) {
            task.run();
            return true;
        }
        return FoliaScheduler.runEntity(plugin, player, task, 0L, retired);
    }

    private void cancelAsync(Stage stage) {
        if (!onPlayer(stage.player, () -> cancel(stage), () -> forget(stage))) {
            forget(stage);
        }
    }

    private void fail(Snapshot snapshot, Throwable failure, boolean unsupported) {
        List<Stage> readers;
        synchronized (this) {
            if (snapshot.closed || snapshot.failed) {
                return;
            }
            snapshot.failed = true;
            readers = List.copyOf(snapshot.readers);
        }
        if (failure != null) {
            plugin.getLogger().log(Level.WARNING, "Unable to prepare arrival terrain in world " + snapshot.key.worldId(), failure);
        }
        for (Stage reader : readers) {
            if (unsupported && stages.get(reader.playerId) == reader) {
                rejectedUntil.put(reader.playerId, System.currentTimeMillis() + 5000);
            }
            cancelAsync(reader);
        }
    }

    private void cancel(Stage stage) {
        if (!stages.remove(stage.playerId, stage)) return;
        release(stage);
        if (stage.player.isOnline()) {
            views.sendArrival(stage.player, new ArrivalMessage.Cancel(stage.token, 1));
        }
    }

    private void forget(Stage stage) {
        stages.remove(stage.playerId, stage);
        release(stage);
    }

    private void forget(UUID playerId) {
        Stage stage = stages.remove(playerId);
        if (stage != null) {
            release(stage);
        }
    }

    private void release(Stage stage) {
        if (!stage.closed.compareAndSet(false, true)) {
            return;
        }
        Snapshot snapshot = stage.snapshot;
        synchronized (this) {
            snapshot.waiting.remove(stage);
            snapshot.readers.remove(stage);
            if (!snapshot.readers.isEmpty()) {
                return;
            }
            snapshot.closed = true;
            snapshots.remove(snapshot.key, snapshot);
            openSnapshots--;
            retainedBytes -= snapshot.bytes;
            Arrays.fill(snapshot.chunks, null);
        }
        for (ChunkLease lease : snapshot.leases) {
            try {
                lease.close();
            } catch (RuntimeException failure) {
                plugin.getLogger().log(Level.WARNING, "Unable to release arrival terrain in world " + snapshot.key.worldId(), failure);
            }
        }
        snapshot.leases.clear();
    }

    private static boolean validTarget(Location target) {
        try {
            pose(target);
        } catch (IllegalArgumentException invalid) {
            return false;
        }
        // Even the outer columns must fit the chunk coordinates permitted by ArrivalMessage.
        return Math.abs(target.getBlockX() >> 4) <= 1_875_000 - RADIUS
            && Math.abs(target.getBlockZ() >> 4) <= 1_875_000 - RADIUS;
    }

    private static TravelMessage.TravelPose pose(Location location) {
        return new TravelMessage.TravelPose(location.getX(), location.getY(), location.getZ(), location.getYaw(), location.getPitch());
    }

    public static final class Attempt {
        private static final Attempt EMPTY = new Attempt(null, null, null);
        private final BukkitArrivalPreparation service;
        private final Stage stage;
        private final Location destination;
        private final AtomicBoolean terminal = new AtomicBoolean();
        private final AtomicBoolean resumed = new AtomicBoolean();
        private World departureWorld;
        private boolean waited;

        private Attempt(BukkitArrivalPreparation service, Stage stage, Location destination) {
            this.service = service;
            this.stage = stage;
            this.destination = destination;
        }

        public boolean waitedForPreparation() {
            return waited;
        }

        public void beforeTeleport() {
            if (stage != null && !terminal.get()) {
                service.commit(stage, destination);
            }
        }

        public void complete() {
            if (stage != null && terminal.compareAndSet(false, true)) {
                service.forget(stage);
            }
        }

        public void cancel() {
            if (stage != null && terminal.compareAndSet(false, true)) {
                service.cancelAsync(stage);
            }
        }

        private void await(Consumer<Attempt> continuation, Runnable retired, int remaining) {
            if (resumed.get()) {
                return;
            }
            Stage current = service.stages.get(stage.playerId);
            if (terminal.get() || service.stopping || !stage.player.isOnline()
                || stage.player.getWorld() != departureWorld || current != null && current != stage) {
                retire(retired);
                return;
            }
            if (current == null || stage.state != null && stage.state.renderReady(System.currentTimeMillis())) {
                resume(continuation);
                return;
            }
            if (remaining == 0 || !ChunkPreSendSettings.active().usable() || service.dirty(stage)) {
                service.cancel(stage);
                resume(continuation);
                return;
            }
            waited = true;
            if (!FoliaScheduler.runEntity(service.plugin, stage.player, () -> await(continuation, retired, remaining - 1),
                1L, () -> retire(retired))) {
                retire(retired);
            }
        }

        private void resume(Consumer<Attempt> continuation) {
            if (resumed.compareAndSet(false, true)) {
                continuation.accept(this);
            }
        }

        private void retire(Runnable retired) {
            if (resumed.compareAndSet(false, true)) {
                cancel();
                retired.run();
            }
        }

    }

    private record Destination(UUID worldId, int centerX, int centerZ) {}

    // Split once at capture. Message construction still copies each fragment for the individual sink.
    private record Column(int length, byte[][] fragments) {
        static Column split(byte[] payload) {
            int size = ArrivalMessage.FRAGMENT_BYTES;
            if (payload.length <= size) return new Column(payload.length, new byte[][]{payload});
            byte[][] fragments = new byte[Math.ceilDiv(payload.length, size)][];
            for (int i = 0; i < fragments.length; i++) {
                fragments[i] = Arrays.copyOfRange(payload, i * size, Math.min(payload.length, (i + 1) * size));
            }
            return new Column(payload.length, fragments);
        }
    }

    private static final class Snapshot {
        private static final WorldChangeFilter ALL = new WorldChangeFilter() {
            public boolean affectsBlock(int x, int y, int z) { return true; }
            public boolean affectsColumn(int x, int z) { return true; }
        };
        private final Destination key;
        private final World world;
        private final WorldChangeTracker tracker;
        private final long deadline;
        private final List<ChunkPosition> positions = new ArrayList<>();
        private final List<ChunkLease> leases = new ArrayList<>();
        private final Set<Stage> readers = new LinkedHashSet<>();
        private final Set<Stage> waiting = new LinkedHashSet<>();
        private final Column[] chunks;
        private long version;
        private volatile boolean closed;
        private volatile boolean failed;
        private ChunkWorldContext context;
        private TravelMessage.TravelWorld travelWorld;
        private String fingerprint;
        private boolean loading;
        private long bytes;
        private int captured;

        private Snapshot(Destination key, World world, WorldChangeTracker tracker, long now) {
            this.key = key;
            this.world = world;
            this.tracker = tracker;
            version = tracker.currentVersion();
            deadline = now + LIFETIME_TICKS * 50L;
            for (int z = -RADIUS; z <= RADIUS; z++) {
                for (int x = -RADIUS; x <= RADIUS; x++) {
                    positions.add(new ChunkPosition(key.centerX() + x, key.centerZ() + z));
                }
            }
            positions.sort(Comparator.comparingInt(this::radius)
                .thenComparingInt(pos -> Math.abs(pos.x() - key.centerX()) + Math.abs(pos.z() - key.centerZ())));
            chunks = new Column[positions.size()];
        }

        private int radius(ChunkPosition position) {
            return Math.max(Math.abs(position.x() - key.centerX()), Math.abs(position.z() - key.centerZ()));
        }

        // The change log also fences a world unload, even if the world is reloaded with the same UUID.
        private synchronized boolean dirty(long now) {
            if (closed || failed || now >= deadline || tracker != Wormholes.projectionChangeTracker) {
                return true;
            }
            if (version != tracker.currentVersion()) {
                long next = tracker.unaffectedThrough(key.worldId(), key.centerX() - RADIUS, key.centerZ() - RADIUS,
                    key.centerX() + RADIUS, key.centerZ() + RADIUS, version, ALL);
                if (next == WorldChangeTracker.AFFECTED) {
                    return true;
                }
                version = next;
            }
            return false;
        }
    }

    private static final class Stage {
        private final UUID token = UUID.randomUUID();
        private final Player player;
        private final UUID playerId;
        private final Location destination;
        private final Snapshot snapshot;
        private final long created;
        private final long deadline;
        private final AtomicBoolean closed = new AtomicBoolean();
        private volatile ArrivalPreparedState state;
        private volatile boolean claimed;
        private int index;
        private int fragment;
        private long sendWindow;
        private int sentBytes;

        private Stage(Player player, UUID id, Location destination, Snapshot snapshot, boolean claimed, long now) {
            this.player = player;
            this.playerId = id;
            this.destination = destination;
            this.snapshot = snapshot;
            this.claimed = claimed;
            this.created = now;
            this.deadline = snapshot.deadline;
        }

        private int lifetimeTicks() {
            return (int) Math.clamp(Math.ceilDiv(deadline - created, 50L), 1L, LIFETIME_TICKS);
        }

        private boolean matches(Location target) {
            return validTarget(target) && target.getWorld() == snapshot.world && (target.getBlockX() >> 4) == snapshot.key.centerX()
                && (target.getBlockZ() >> 4) == snapshot.key.centerZ() && Math.abs(target.getY() - destination.getY()) <= 8;
        }
    }
}
