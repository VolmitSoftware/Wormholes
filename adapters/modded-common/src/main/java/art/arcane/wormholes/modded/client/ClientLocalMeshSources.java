package art.arcane.wormholes.modded.client;

import art.arcane.wormholes.modded.MinecraftBlockEntityTags;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.wormholes.modded.clientview.MinecraftLightSnapshot;
import art.arcane.optics.stream.Brick;
import art.arcane.optics.stream.BrickCodec;
import art.arcane.optics.stream.ViewStreamCapability;
import art.arcane.optics.stream.EnvironmentState;
import art.arcane.optics.stream.ViewStreamMessage;
import art.arcane.optics.stream.ViewStreamProtocolException;
import art.arcane.optics.stream.ViewStreamLimits;
import art.arcane.optics.stream.SectionBiomes;
import art.arcane.optics.fidelity.BlockEntitySample;
import art.arcane.optics.fidelity.BlockEntitySanitizer;
import art.arcane.optics.client.MeshPlan;
import art.arcane.optics.math.BlockBox;
import art.arcane.optics.math.Face;
import art.arcane.optics.frame.OpticTransform;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

public final class ClientLocalMeshSources {
    private static final long SNAPSHOT_BUDGET = 64 * 1024 * 1024L;
    private static final long CAPTURE_SLICE_NANOS = 2_000_000L;
    /** The record, its biome names and block entity map. */
    private static final long SNAPSHOT_BASE_BYTES = 1_024L;
    /** The copied block and sky light layers. */
    private static final long SNAPSHOT_LIGHT_BYTES = 2L * 2_048L;
    /** The copied block states at the widest palette, 15 bits a cell, and the biome container. */
    private static final long SNAPSHOT_STATE_BYTES = 8_192L + 1_024L;
    private static final double PLANE_SIDE_NUDGE = 1.0E-3D;
    private static final int CAPTURES_IN_FLIGHT = 256;
    private static final long[] NO_SECTIONS = new long[0];
    /** A display section samples its own source section and the 26 around it, so this many displays depend on one source. */
    private static final int SAMPLED_SECTIONS = 27;
    private static final Executor PLANNER = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon()
        .priority(Thread.NORM_PRIORITY - 1).name("Wormholes mesh planner").factory());
    private static final Executor CAPTURE = Executors.newFixedThreadPool(Math.max(1, Runtime.getRuntime().availableProcessors() / 4),
        Thread.ofPlatform().daemon().priority(Thread.NORM_PRIORITY - 1).name("Wormholes mesh capture ", 0).factory());
    private final LinkedHashMap<SnapshotKey, Snapshot> snapshots = new LinkedHashMap<>(128, 0.75F, true);
    private final LinkedHashMap<SnapshotKey, WeakReference<ClientLevel>> pendingSnapshots = new LinkedHashMap<>();
    private final Map<Integer, Route> routes = new HashMap<>();
    private final Consumer<ViewStreamMessage> sender;
    private final Levels levels;
    private final LongSupplier nanoTime;
    private final Executor planner;
    private final Executor capture;
    private ClientLevel level;
    private int nextRoute;
    private long snapshotBytes;
    private long tick;
    private long epoch;
    private boolean epochKnown;

    /** The levels the client still holds besides the current one, such as the level a crossing just left. */
    @FunctionalInterface
    public interface Levels {
        /** A held level of {@code dimension} other than the current level, or null. */
        ClientLevel retained(String dimension);
    }

    public ClientLocalMeshSources(Consumer<ViewStreamMessage> sender, Levels levels) {
        this(sender, levels, System::nanoTime, PLANNER, CAPTURE);
    }

    ClientLocalMeshSources(Consumer<ViewStreamMessage> sender, Levels levels, LongSupplier nanoTime, Executor planner, Executor capture) {
        this.sender = sender;
        this.levels = levels;
        this.nanoTime = nanoTime;
        this.planner = planner;
        this.capture = capture;
    }

    public long bytes() {
        return snapshotBytes;
    }

    /** Work the routes still have before their views hold exactly their selections: plans, queued sections, captures and drops. */
    public int pending() {
        int pending = 0;
        for (Route route : routes.values()) {
            pending += (route.planning != null ? 1 : 0) + route.dirty.size() + route.capturing.size()
                + Math.max(0, route.selection.length - route.cursor) + route.dropping.length - route.dropCursor;
        }
        return pending;
    }

    public void clear() {
        snapshots.clear();
        pendingSnapshots.clear();
        snapshotBytes = 0;
        routes.clear();
        level = null;
        nextRoute = 0;
        epochKnown = false;
    }

    public void blockChanged(Object world, BlockPos position) {
        if (!(world instanceof ClientLevel current) || ClientMeshEntities.active() != null) {
            return;
        }
        String name = world(current);
        for (Route route : routes.values()) {
            if (!route.world.equals(name)) {
                continue;
            }
            route.display.cellInto(position.getX(), position.getY(), position.getZ(), route.cell);
            long display = SectionPos.asLong(route.cell[0] >> 4, route.cell[1] >> 4, route.cell[2] >> 4);
            if (route.derived.containsKey(display)) {
                route.refreshing.add(display);
                route.dirty.addAndMoveToFirst(display);
            }
        }
        dirty(current, SectionPos.asLong(position.getX() >> 4, position.getY() >> 4, position.getZ() >> 4));
    }

    public void chunkChanged(Object world, int x, int z) {
        if (!(world instanceof ClientLevel current) || ClientMeshEntities.active() != null) {
            return;
        }
        String name = world(current);
        LevelChunk loaded = current.getChunkSource().getChunk(x, z, ChunkStatus.FULL, false);
        if (loaded != null) {
            for (int y = loaded.getMinSectionY(); y < loaded.getMinSectionY() + loaded.getSectionsCount(); y++) {
                long section = SectionPos.asLong(x, y, z);
                Snapshot removed = snapshots.remove(new SnapshotKey(name, section));
                if (removed != null) {
                    snapshotBytes -= removed.bytes;
                }
                enqueueSnapshot(current, section);
            }
        }
        for (Route route : routes.values()) {
            if (route.source != current) {
                continue;
            }
            route.cursor = 0;
            LongOpenHashSet sources = route.columns.get(SectionPos.asLong(x, 0, z));
            if (sources != null) {
                for (LongIterator source = sources.iterator(); source.hasNext();) {
                    for (LongIterator display = route.dependents.get(source.nextLong()).iterator(); display.hasNext();) {
                        route.enqueue(display.nextLong());
                    }
                }
            }
            if (!route.capturing.isEmpty()) {
                route.changedColumns.put(SectionPos.asLong(x, 0, z), ++route.changes);
            }
        }
    }

    public boolean localEntity(int portalKey, UUID id) {
        Route route = routes.get(portalKey);
        return route != null && route.entities.contains(id);
    }

    public Set<UUID> entities(int portalKey) {
        Route route = routes.get(portalKey);
        return route == null ? Set.of() : Set.copyOf(route.entities);
    }

    public void update(ClientViewSession session, ClientLevel current, double eyeX, double eyeY, double eyeZ) throws ViewStreamProtocolException {
        tick++;
        if (session.acceptMessage() != null) {
            long currentEpoch = session.acceptMessage().hashSalt();
            if (epochKnown && epoch != currentEpoch) {
                retract(session);
                clear();
            }
            epoch = currentEpoch;
            epochKnown = true;
        }
        level = current;
        capturePending();
        session.flushCached(sender);
        if (!session.active() || !session.has(ViewStreamCapability.MESH_RENDER) || !session.has(ViewStreamCapability.CLIENT_MIRROR)) {
            retract(session);
            routes.clear();
            return;
        }
        routes.entrySet().removeIf(entry -> session.portal(entry.getKey()) == null || session.meshes().view(entry.getKey()) == null);
        for (ClientPortal portal : session.portals().values()) {
            EnvironmentState environment = session.environment(portal.portalKey());
            ClientMeshSections.View view = session.meshes().view(portal.portalKey());
            ClientLevel source = environment == null ? null : source(environment, current);
            boolean local = source != null;
            if (view == null || environment == null || !local && !session.has(ViewStreamCapability.MESH_REUSE)) {
                Route removed = routes.remove(portal.portalKey());
                if (removed != null) {
                    release(session, removed);
                }
                continue;
            }
            Vec3d eye = sourceEye(session, portal, new Vec3d(eyeX, eyeY, eyeZ), world(current));
            if (eye == null) {
                Route removed = routes.remove(portal.portalKey());
                if (removed != null) {
                    release(session, removed);
                }
                continue;
            }
            Route route = routes.get(portal.portalKey());
            if (route == null || route.generation != view.generation() || !route.transform.equals(environment.transform()) || route.source != source) {
                Route replacement = new Route(portal, view, environment.transform(), environment.world().dimensionKey(), source);
                if (route != null && route.view == view && route.transform.equals(environment.transform()) && route.source == source) {
                    replacement.selected = route.selected;
                    replacement.dropping = Arrays.copyOfRange(route.dropping, route.dropCursor, route.dropping.length);
                    for (Long2ObjectMap.Entry<Derived> entry : route.derived.long2ObjectEntrySet()) {
                        replacement.put(entry.getLongKey(), entry.getValue());
                    }
                    for (long key : route.derived.keySet()) {
                        if (replacement.inBounds(key)) {
                            if (local) {
                                replacement.added.add(coordinate(key));
                            }
                        }
                    }
                } else if (route != null) {
                    release(session, route);
                }
                route = replacement;
                routes.put(portal.portalKey(), route);
            }
            if (route.planning == null && (route.eye == null || tick - route.plannedTick >= 8 && route.eye.distance(eye) > 0.5)) {
                route.plan(portal.geometry(), eye, tick, planner);
            }
            route.adopt();
            if (route.source == current && portal.geometry().mirror() && session.has(ViewStreamCapability.LOCAL_MESH)) {
                updateEntities(route);
            } else {
                route.removedEntities.addAll(route.entities);
                route.entities.clear();
                route.addedEntities.clear();
            }
        }
        if (routes.isEmpty()) {
            return;
        }
        List<Route> active = new ArrayList<>(routes.values());
        long deadline = nanoTime.getAsLong() + CAPTURE_SLICE_NANOS;
        for (Route route : active) {
            drop(session, route, deadline);
        }
        boolean applied = applyCaptures(session, active, deadline, false);
        boolean worked = applied;
        int idle = 0;
        while (idle < active.size() && (!worked || nanoTime.getAsLong() < deadline)) {
            if (nextRoute >= active.size()) {
                nextRoute = 0;
            }
            Route route = active.get(nextRoute++);
            if (route.capturing.size() >= CAPTURES_IN_FLIGHT && applyCaptures(session, List.of(route), deadline, false)) {
                applied = true;
            }
            if (!route.planned || route.capturing.size() >= CAPTURES_IN_FLIGHT) {
                idle++;
                continue;
            }
            Long section = route.dirty.isEmpty() ? null : Long.valueOf(route.dirty.removeFirstLong());
            if (section == null) {
                if (route.cursor >= route.selection.length) {
                    idle++;
                    continue;
                }
                section = route.selection[route.cursor++];
            }
            idle = 0;
            if (!route.inBounds(section) || !route.selected.contains(section.longValue()) || route.capturing.containsKey(section.longValue())) {
                continue;
            }
            if (!route.local && !session.meshes().canPreview(route.key, section.longValue())) {
                continue;
            }
            Derived previous = route.derived.get(section.longValue());
            if (previous != null && !route.refreshing.remove(section.longValue())) {
                continue;
            }
            worked = true;
            Long2ObjectOpenHashMap<Snapshot> samples = samples(route, section.longValue());
            if (samples == null) {
                if (previous != null) {
                    discard(session, route, section.longValue());
                }
                continue;
            }
            ClientMeshSections meshes = session.meshes();
            Job job = new Job(section.longValue(), samples, meshes.epoch(), route.changes);
            route.capturing.put(section.longValue(), job);
            OpticTransform destination = route.destination;
            int key = route.key;
            int generation = route.generation;
            long display = section.longValue();
            ClientPalette palette = session.palette();
            job.result = CompletableFuture.supplyAsync(() -> build(meshes, palette, key, generation, display,
                Capture.of(destination, SectionPos.x(display) << 4, SectionPos.y(display) << 4, SectionPos.z(display) << 4, samples)),
                route.local ? capture : Runnable::run);
        }
        applyCaptures(session, active, deadline, !applied);
        for (Route route : active) {
            if (!route.cached.isEmpty() && session.has(ViewStreamCapability.MESH_REUSE)) {
                session.cacheClaims(route.key, route.cached);
                route.cached.clear();
            }
            if (session.has(ViewStreamCapability.LOCAL_MESH)) {
                flush(route, true, route.added, route.addedEntities);
                flush(route, false, route.removed, route.removedEntities);
            } else {
                route.added.clear();
                route.addedEntities.clear();
                route.removed.clear();
                route.removedEntities.clear();
            }
        }
    }

    /** The level that holds the content of a view showing {@code environment}: the current level or a retained one. */
    private ClientLevel source(EnvironmentState environment, ClientLevel current) {
        String content = environment.world().dimensionKey();
        return content.equals(world(current)) ? current : levels.retained(content);
    }

    /**
     * The eye {@code portal}'s sections are selected from. A root view whose aperture lies in another level than
     * {@code currentWorld}, such as the return view of a crossing, is seen from the eye carried into the aperture's level
     * and placed on the side the view is seen from; it has none unless its content is the current level.
     */
    static Vec3d sourceEye(ClientViewSession session, ClientPortal portal, Vec3d eye, String currentWorld) {
        List<OpticTransform> ancestors = new ArrayList<>();
        ClientPortal root = portal;
        int parent = portal.geometry().parentPortalKey();
        Set<Integer> visited = new HashSet<>();
        visited.add(portal.portalKey());
        while (parent != 0) {
            if (!visited.add(parent) || ancestors.size() >= ViewStreamLimits.MAX_GEOMETRY_DEPTH) {
                return null;
            }
            ClientPortal ancestor = session.portal(parent);
            EnvironmentState environment = session.environment(parent);
            if (ancestor == null || environment == null) {
                return null;
            }
            ancestors.add(environment.transform());
            root = ancestor;
            parent = ancestor.geometry().parentPortalKey();
        }
        String rootWorld = session.rootSourceWorld(root.portalKey());
        if (rootWorld != null && !rootWorld.equals(currentWorld)) {
            EnvironmentState environment = session.environment(root.portalKey());
            if (environment == null || !environment.world().dimensionKey().equals(currentWorld)) {
                return null;
            }
            eye = viewingSide(root.geometry(), environment.transform().point(eye));
        }
        for (int index = ancestors.size() - 1; index >= 0; index--) {
            eye = ancestors.get(index).inverse().point(eye);
        }
        var sample = session.affine(portal.portalKey());
        return sample == null ? eye : portal.templateToSource(sample).inverse().point(eye);
    }

    private static Vec3d viewingSide(ApertureDescriptor geometry, Vec3d eye) {
        double distance = geometry.signedDistance(eye.x(), eye.y(), eye.z());
        double placed = Math.max(Math.abs(distance), PLANE_SIDE_NUDGE);
        double shift = (geometry.frontSide() ? placed : -placed) - distance;
        Face normal = geometry.facingDirection();
        return new Vec3d(eye.x() + normal.x() * shift, eye.y() + normal.y() * shift, eye.z() + normal.z() * shift);
    }

    private void dirty(ClientLevel current, long source) {
        String name = world(current);
        SnapshotKey key = new SnapshotKey(name, source);
        Snapshot removed = snapshots.remove(key);
        if (current == level) {
            enqueueSnapshot(current, source);
        } else {
            pendingSnapshots.remove(key);
        }
        if (removed != null) {
            snapshotBytes -= removed.bytes;
        }
        for (Route route : routes.values()) {
            if (route.world.equals(name)) {
                LongSet dependents = route.dependents.get(source);
                if (dependents != null) {
                    for (LongIterator display = dependents.iterator(); display.hasNext();) {
                        route.enqueue(display.nextLong());
                    }
                }
                if (!route.capturing.isEmpty()) {
                    route.changedSections.put(source, ++route.changes);
                }
            }
        }
    }

    private void updateEntities(Route route) {
        Set<UUID> present = new HashSet<>();
        for (Entity entity : level.entitiesForRendering()) {
            if (!entity.isRemoved() && !ClientMeshEntities.hiddenFromWorld(entity) && entity != Minecraft.getInstance().player) {
                present.add(entity.getUUID());
                if (!route.entities.contains(entity.getUUID())) {
                    route.addedEntities.add(entity.getUUID());
                    WormholesClient client = WormholesClient.instance();
                    if (client != null && client.tickState().entities() != null) {
                        client.tickState().entities().suppress(route.key, entity.getUUID());
                    }
                }
            }
        }
        for (UUID id : route.entities) {
            if (!present.contains(id)) {
                route.removedEntities.add(id);
            }
        }
        route.entities.clear();
        route.entities.addAll(present);
    }

    /**
     * Applies finished captures until {@code deadline}, or at least one when {@code first}. Returns whether it applied any.
     */
    private boolean applyCaptures(ClientViewSession session, List<Route> active, long deadline, boolean first) throws ViewStreamProtocolException {
        boolean applied = false;
        for (Route route : active) {
            for (Iterator<Job> iterator = route.capturing.values().iterator(); iterator.hasNext();) {
                if ((applied || !first) && nanoTime.getAsLong() >= deadline) {
                    return applied;
                }
                Job job = iterator.next();
                if (!job.result.isDone()) {
                    continue;
                }
                iterator.remove();
                applied = true;
                ClientMeshSections.Section result;
                try {
                    result = job.result.join();
                } catch (java.util.concurrent.CompletionException failure) {
                    throw new ViewStreamProtocolException("Unable to capture a local mesh section", failure.getCause());
                }
                boolean stale = job.epoch != session.meshes().epoch() || route.changedSince(job);
                if (route.capturing.isEmpty()) {
                    route.changedSections.clear();
                    route.changedColumns.clear();
                }
                if (stale || !route.selected.contains(job.display) || !route.inBounds(job.display)) {
                    if (stale) {
                        route.enqueue(job.display);
                    }
                    continue;
                }
                apply(session, route, job, result);
            }
        }
        return applied;
    }

    /** Packs {@code capture} into a mesh section off the client thread, or null when its sources were unavailable. */
    private static ClientMeshSections.Section build(ClientMeshSections meshes, ClientPalette palette, int key, int generation, long display,
                                                    Capture capture) {
        if (capture == null) {
            return null;
        }
        int[] ids = new int[capture.states.length];
        BlockState lastState = null;
        int lastId = ViewStreamLimits.PALETTE_AIR;
        for (int cell = 0; cell < ids.length; cell++) {
            BlockState state = capture.states[cell];
            if (state != lastState) {
                lastState = state;
                lastId = state == null ? ViewStreamLimits.PALETTE_AIR : palette.localId(state);
            }
            ids[cell] = lastId;
        }
        Brick brick = BrickCodec.pack(0, ids).withLight(capture.block, capture.sky).withBlockEntities(capture.entities);
        try {
            return meshes.localSection(new ViewStreamMessage.MeshSection(key, generation, SectionPos.x(display), SectionPos.y(display),
                SectionPos.z(display), 1, 0, brick, capture.biomes));
        } catch (ViewStreamProtocolException failure) {
            throw new java.util.concurrent.CompletionException(failure);
        }
    }

    private void apply(ClientViewSession session, Route route, Job job, ClientMeshSections.Section next) {
        long section = job.display;
        Derived previous = route.derived.get(section);
        if (next == null) {
            if (previous != null) {
                discard(session, route, section);
            }
            return;
        }
        LongSet dependencies = new LongOpenHashSet(job.samples.keySet());
        ViewStreamMessage.MeshClaim claim = route.local ? null : session.meshes().preview(route.key, section, next);
        if (route.local ? session.meshes().local(route.key, section, next) : claim != null) {
            route.put(section, new Derived(session.meshes().view(route.key).section(section), dependencies));
            if (previous == null && route.local) {
                route.added.add(coordinate(section));
            }
            if (claim != null) {
                route.cached.add(claim);
            }
        }
    }

    private void discard(ClientViewSession session, Route route, long section) {
        if (route.local) {
            session.meshes().local(route.key, section, null);
        }
        route.remove(section);
        if (route.local) {
            route.removed.add(coordinate(section));
        }
    }

    /**
     * The source sections the display section at {@code display} is captured from, cells and biome halo alike, or null
     * when any of them is unavailable.
     */
    private Long2ObjectOpenHashMap<Snapshot> samples(Route route, long display) {
        int x = SectionPos.x(display) << 4;
        int y = SectionPos.y(display) << 4;
        int z = SectionPos.z(display) << 4;
        if (route.local) {
            for (int dx : new int[] {-8, 23}) {
                for (int dy : new int[] {-8, 23}) {
                    for (int dz : new int[] {-8, 23}) {
                        route.destination.cellInto(x + dx, y + dy, z + dz, route.cell);
                        if (chunk(route, route.cell[0] >> 4, route.cell[2] >> 4) == null) {
                            return null;
                        }
                    }
                }
            }
        }
        int low = Math.min(0, -SectionBiomes.PADDING);
        int high = Math.max(15, 28 - SectionBiomes.PADDING);
        route.destination.cellInto(x + low, y + low, z + low, route.cell);
        int ax = route.cell[0];
        int ay = route.cell[1];
        int az = route.cell[2];
        route.destination.cellInto(x + high, y + high, z + high, route.cell);
        int minX = Math.min(ax, route.cell[0]) >> 4;
        int minY = Math.min(ay, route.cell[1]) >> 4;
        int minZ = Math.min(az, route.cell[2]) >> 4;
        int maxX = Math.max(ax, route.cell[0]) >> 4;
        int maxY = Math.max(ay, route.cell[1]) >> 4;
        int maxZ = Math.max(az, route.cell[2]) >> 4;
        Long2ObjectOpenHashMap<Snapshot> samples = new Long2ObjectOpenHashMap<>(27);
        LongSet dependencies = new LongOpenHashSet(27);
        BlockPos.MutableBlockPos position = new BlockPos.MutableBlockPos();
        for (int sx = minX; sx <= maxX; sx++) {
            for (int sy = minY; sy <= maxY; sy++) {
                for (int sz = minZ; sz <= maxZ; sz++) {
                    position.set(sx << 4, sy << 4, sz << 4);
                    if (snapshot(route, position, dependencies, samples) == null) {
                        return null;
                    }
                }
            }
        }
        return samples;
    }

    private Snapshot snapshot(Route route, BlockPos position, LongSet dependencies, Long2ObjectOpenHashMap<Snapshot> sourceSamples) {
        long key = SectionPos.asLong(position.getX() >> 4, position.getY() >> 4, position.getZ() >> 4);
        Snapshot captured = sourceSamples.get(key);
        if (captured != null) {
            return captured;
        }
        dependencies.add(key);
        SnapshotKey identity = new SnapshotKey(route.world, key);
        Snapshot previous = snapshots.get(identity);
        if (!route.local) {
            if (previous != null) {
                sourceSamples.put(key, previous);
            }
            return previous;
        }
        LevelChunk chunk = chunk(route, position.getX() >> 4, position.getZ() >> 4);
        if (chunk == null) {
            return null;
        }
        if (previous != null && previous.chunk.get() == chunk) {
            sourceSamples.put(key, previous);
            return previous;
        }
        Snapshot next = Snapshot.capture(route.source, chunk, SectionPos.y(key));
        store(identity, next);
        sourceSamples.put(key, next);
        return next;
    }

    private static LevelChunk chunk(Route route, int x, int z) {
        return route.source.getChunkSource().getChunk(x, z, ChunkStatus.FULL, false);
    }

    private void retract(ClientViewSession session) {
        for (Route route : routes.values()) {
            release(session, route);
        }
    }

    /** Releases the sections the adopted plans left out until {@code deadline}, at least one a call; the rest wait for the next call. */
    private void drop(ClientViewSession session, Route route, long deadline) {
        while (route.dropCursor < route.dropping.length) {
            long key = route.dropping[route.dropCursor++];
            Derived dropped = route.selected.contains(key) ? null : route.derived.remove(key);
            if (dropped != null) {
                if (route.local) {
                    session.meshes().local(route.key, key, null);
                }
                if (route.local && route.inBounds(key)) {
                    route.removed.add(coordinate(key));
                }
                route.added.remove(coordinate(key));
                route.unindex(key, dropped);
                if (nanoTime.getAsLong() >= deadline) {
                    break;
                }
            }
        }
        if (route.dropCursor == route.dropping.length) {
            route.dropping = NO_SECTIONS;
            route.dropCursor = 0;
        }
    }

    private void release(ClientViewSession session, Route route) {
        for (long section : route.derived.keySet()) {
            if (route.local) {
                session.meshes().local(route.key, section, null);
            }
            if (route.local && route.inBounds(section)) {
                route.removed.add(coordinate(section));
            }
        }
        route.removedEntities.addAll(route.entities);
        if (session.active() && session.has(ViewStreamCapability.LOCAL_MESH)) {
            flush(route, false, route.removed, route.removedEntities);
        }
    }

    private void flush(Route route, boolean available, List<ViewStreamMessage.MeshCoordinate> sections, List<UUID> entities) {
        while (!sections.isEmpty() || !entities.isEmpty()) {
            int sectionCount = Math.min(sections.size(), ViewStreamMessage.MeshLocal.MAX_SECTIONS);
            int entityCount = Math.min(entities.size(), ViewStreamMessage.MeshLocal.MAX_ENTITIES);
            sender.accept(new ViewStreamMessage.MeshLocal(route.key, route.generation, ++route.sequence, available,
                sections.subList(0, sectionCount), entities.subList(0, entityCount)));
            sections.subList(0, sectionCount).clear();
            entities.subList(0, entityCount).clear();
        }
    }

    private static ViewStreamMessage.MeshCoordinate coordinate(long key) {
        return new ViewStreamMessage.MeshCoordinate(SectionPos.x(key), SectionPos.y(key), SectionPos.z(key));
    }

    private static final class Route {
        private final int key;
        private final int generation;
        private final ClientMeshSections.View view;
        private final OpticTransform transform;
        private final OpticTransform display;
        private final OpticTransform destination;
        private final int[] cell = new int[3];
        private final String world;
        private final ClientLevel source;
        private final boolean local;
        private final List<ViewStreamMessage.MeshClaim> cached = new ArrayList<>();
        private long[] selection = NO_SECTIONS;
        /** Replaced by each adopted plan, never changed in place, so a plan in flight can read the one it replaces. */
        private LongOpenHashSet selected = new LongOpenHashSet();
        /** Derived sections the adopted plans left out, released from {@link #dropCursor} on; one a later plan selects again stays. */
        private long[] dropping = NO_SECTIONS;
        private int dropCursor;
        private CompletableFuture<Plan> planning;
        private boolean planned;
        private final LongLinkedOpenHashSet dirty = new LongLinkedOpenHashSet();
        private final LongOpenHashSet refreshing = new LongOpenHashSet();
        private final Long2ObjectOpenHashMap<Derived> derived = new Long2ObjectOpenHashMap<>();
        private final Long2ObjectOpenHashMap<Job> capturing = new Long2ObjectOpenHashMap<>();
        /** When each source section, and each chunk column keyed as its section at y 0, last changed while captures were in flight. */
        private final Long2LongOpenHashMap changedSections = new Long2LongOpenHashMap();
        private final Long2LongOpenHashMap changedColumns = new Long2LongOpenHashMap();
        private long changes;
        private final Long2ObjectOpenHashMap<LongOpenHashSet> dependents = new Long2ObjectOpenHashMap<>();
        /** The keys of {@link #dependents} by chunk column, keyed as the column's section at y 0. */
        private final Long2ObjectOpenHashMap<LongOpenHashSet> columns = new Long2ObjectOpenHashMap<>();
        private final Set<UUID> entities = new HashSet<>();
        private final List<ViewStreamMessage.MeshCoordinate> added = new ArrayList<>();
        private final List<ViewStreamMessage.MeshCoordinate> removed = new ArrayList<>();
        private final List<UUID> addedEntities = new ArrayList<>();
        private final List<UUID> removedEntities = new ArrayList<>();
        private int cursor;
        private int sequence;
        private Vec3d eye;
        private long plannedTick;

        private boolean inBounds(long section) {
            return inBounds(view.bounds(), section);
        }

        private static boolean inBounds(BlockBox bounds, long section) {
            long x = (long) SectionPos.x(section) << 4;
            long y = (long) SectionPos.y(section) << 4;
            long z = (long) SectionPos.z(section) << 4;
            return x + 16 > bounds.minX() && x < (long) bounds.minX() + bounds.sizeX()
                && y + 16 > bounds.minY() && y < (long) bounds.minY() + bounds.sizeY()
                && z + 16 > bounds.minZ() && z < (long) bounds.minZ() + bounds.sizeZ();
        }

        private void enqueue(long key) {
            refreshing.add(key);
            dirty.add(key);
        }

        private boolean changedSince(Job job) {
            if (changedSections.isEmpty() && changedColumns.isEmpty()) {
                return false;
            }
            for (LongIterator iterator = job.samples.keySet().iterator(); iterator.hasNext();) {
                long source = iterator.nextLong();
                if (changedSections.get(source) > job.started
                    || changedColumns.get(SectionPos.asLong(SectionPos.x(source), 0, SectionPos.z(source))) > job.started) {
                    return true;
                }
            }
            return false;
        }

        private void put(long display, Derived value) {
            Derived previous = derived.put(display, value);
            if (previous != null && previous.dependencies.equals(value.dependencies)) {
                return;
            }
            if (previous != null) {
                unindex(display, previous);
            }
            for (LongIterator iterator = value.dependencies.iterator(); iterator.hasNext();) {
                long source = iterator.nextLong();
                LongOpenHashSet displays = dependents.get(source);
                if (displays == null) {
                    displays = new LongOpenHashSet(SAMPLED_SECTIONS);
                    dependents.put(source, displays);
                    columns.computeIfAbsent(SectionPos.asLong(SectionPos.x(source), 0, SectionPos.z(source)), key -> new LongOpenHashSet()).add(source);
                }
                displays.add(display);
            }
        }

        private void remove(long display) {
            Derived removed = derived.remove(display);
            if (removed != null) {
                unindex(display, removed);
            }
        }

        private void unindex(long display, Derived value) {
            for (LongIterator iterator = value.dependencies.iterator(); iterator.hasNext();) {
                long source = iterator.nextLong();
                LongOpenHashSet displays = dependents.get(source);
                displays.remove(display);
                if (displays.isEmpty()) {
                    dependents.remove(source);
                    long column = SectionPos.asLong(SectionPos.x(source), 0, SectionPos.z(source));
                    LongOpenHashSet sources = columns.get(column);
                    sources.remove(source);
                    if (sources.isEmpty()) {
                        columns.remove(column);
                    }
                }
            }
        }

        private Route(ClientPortal portal, ClientMeshSections.View view, OpticTransform transform, String world, ClientLevel source) {
            this.world = world;
            this.source = source;
            this.local = source != null;
            this.key = portal.portalKey();
            this.view = view;
            this.generation = view.generation();
            this.transform = transform;
            this.display = transform.cellAligned();
            this.destination = display.inverse();
        }

        /** Plans the sections seen from {@code eye} on {@code planner}; {@link #adopt} applies the plan once it lands. */
        private void plan(ApertureDescriptor geometry, Vec3d eye, long tick, Executor planner) {
            this.eye = eye;
            plannedTick = tick;
            BlockBox bounds = view.bounds();
            LongOpenHashSet previous = selected;
            planning = CompletableFuture.supplyAsync(() -> Plan.of(geometry, bounds, eye, previous), planner);
        }

        private void adopt() {
            if (planning == null || !planning.isDone()) {
                return;
            }
            Plan plan = planning.join();
            planning = null;
            selection = plan.order();
            selected = plan.selected();
            long[] left = plan.dropped();
            int remaining = dropping.length - dropCursor;
            if (remaining > 0) {
                long[] merged = Arrays.copyOfRange(dropping, dropCursor, dropping.length + left.length);
                System.arraycopy(left, 0, merged, remaining, left.length);
                left = merged;
            }
            dropping = left;
            dropCursor = 0;
            cursor = 0;
            planned = true;
        }
    }

    private record Plan(long[] order, LongOpenHashSet selected, long[] dropped) {
        private static Plan of(ApertureDescriptor geometry, BlockBox bounds, Vec3d eye, LongOpenHashSet previous) {
            List<MeshPlan.Section> sections = MeshPlan.visible(geometry, eye);
            long[] order = new long[sections.size()];
            LongOpenHashSet selected = new LongOpenHashSet(sections.size());
            int count = 0;
            for (MeshPlan.Section section : sections) {
                long key = SectionPos.asLong(section.x(), section.y(), section.z());
                if (Route.inBounds(bounds, key)) {
                    order[count++] = key;
                    selected.add(key);
                }
            }
            long[] dropped = new long[previous.size()];
            int droppedCount = 0;
            for (LongIterator iterator = previous.iterator(); iterator.hasNext();) {
                long key = iterator.nextLong();
                if (!selected.contains(key)) {
                    dropped[droppedCount++] = key;
                }
            }
            return new Plan(Arrays.copyOf(order, count), selected, Arrays.copyOf(dropped, droppedCount));
        }
    }

    private static String world(ClientLevel level) {
        return level.dimension().identifier().toString();
    }

    private void enqueueSnapshot(ClientLevel world, long section) {
        SnapshotKey key = new SnapshotKey(world(world), section);
        pendingSnapshots.put(key, new WeakReference<>(world));
        while (pendingSnapshots.size() > 8192) {
            pendingSnapshots.remove(pendingSnapshots.keySet().iterator().next());
        }
    }

    private void capturePending() {
        long deadline = nanoTime.getAsLong() + 1_000_000L;
        int captured = 0;
        for (Iterator<Map.Entry<SnapshotKey, WeakReference<ClientLevel>>> iterator = pendingSnapshots.entrySet().iterator();
             iterator.hasNext() && captured < 4 && nanoTime.getAsLong() < deadline;) {
            Map.Entry<SnapshotKey, WeakReference<ClientLevel>> entry = iterator.next();
            SnapshotKey key = entry.getKey();
            ClientLevel current = entry.getValue().get();
            iterator.remove();
            if (current != level) {
                continue;
            }
            LevelChunk chunk = current.getChunkSource().getChunk(SectionPos.x(key.section), SectionPos.z(key.section), ChunkStatus.FULL, false);
            if (chunk == null) {
                continue;
            }
            store(key, Snapshot.capture(current, chunk, SectionPos.y(key.section)));
            captured++;
        }
    }

    private void store(SnapshotKey key, Snapshot snapshot) {
        Snapshot previous = snapshots.remove(key);
        if (previous != null) {
            snapshotBytes -= previous.bytes;
        }
        while (snapshotBytes + snapshot.bytes > SNAPSHOT_BUDGET && !snapshots.isEmpty()) {
            Snapshot removed = snapshots.remove(snapshots.keySet().iterator().next());
            snapshotBytes -= removed.bytes;
        }
        snapshots.put(key, snapshot);
        snapshotBytes += snapshot.bytes;
    }

    private record SnapshotKey(String world, long section) {
    }

    private record Derived(ClientMeshSections.Section section, LongSet dependencies) {
    }

    /** A display section being captured off the client thread from source snapshots taken on it. */
    private static final class Job {
        private final long display;
        private final Long2ObjectOpenHashMap<Snapshot> samples;
        private final long epoch;
        /** The route's change count when the capture started; a source changed later makes it stale. */
        private final long started;
        private CompletableFuture<ClientMeshSections.Section> result;

        private Job(long display, Long2ObjectOpenHashMap<Snapshot> samples, long epoch, long started) {
            this.display = display;
            this.samples = samples;
            this.epoch = epoch;
            this.started = started;
        }
    }

    /** One display section read from immutable source snapshots: block states (null for air), light, block entities and biomes. */
    private record Capture(BlockState[] states, byte[] block, byte[] sky, Brick.BlockEntityCell[] entities, SectionBiomes biomes) {
        private static Capture of(OpticTransform destination, int x, int y, int z, Long2ObjectOpenHashMap<Snapshot> samples) {
            int[] cellPosition = new int[3];
            BlockState[] states = new BlockState[4096];
            byte[] block = new byte[2048];
            byte[] sky = new byte[2048];
            List<Brick.BlockEntityCell> entities = new ArrayList<>();
            long sampled = Long.MIN_VALUE;
            Snapshot snapshot = null;
            for (int cell = 0; cell < states.length; cell++) {
                destination.cellInto(x + (cell & 15), y + (cell >> 8), z + (cell >> 4 & 15), cellPosition);
                int px = cellPosition[0];
                int py = cellPosition[1];
                int pz = cellPosition[2];
                long sourceSection = SectionPos.asLong(px >> 4, py >> 4, pz >> 4);
                if (sourceSection != sampled) {
                    snapshot = samples.get(sourceSection);
                    if (snapshot == null) {
                        return null;
                    }
                    sampled = sourceSection;
                }
                int source = (py & 15) << 8 | (pz & 15) << 4 | px & 15;
                if (!snapshot.air) {
                    BlockState state = snapshot.state(source);
                    states[cell] = state.isAir() ? null : state;
                }
                int light = snapshot.lighting.light(px, py, pz);
                block[cell >> 1] |= (byte) ((light & 15) << ((cell & 1) * 4));
                sky[cell >> 1] |= (byte) ((light >> 4 & 15) << ((cell & 1) * 4));
                BlockEntitySample sample = snapshot.blockEntities.isEmpty() ? null : snapshot.blockEntities.get(source);
                if (sample != null) {
                    try {
                        entities.add(new Brick.BlockEntityCell(cell, BlockEntitySample.encode(sample)));
                    } catch (IOException failure) {
                        throw new java.io.UncheckedIOException(failure);
                    }
                }
            }
            List<String> biomes = new ArrayList<>();
            Map<String, Integer> biomeIds = new HashMap<>();
            byte[] indices = new byte[SectionBiomes.INDEX_BYTES];
            for (int cell = 0; cell < SectionBiomes.CELLS; cell++) {
                destination.cellInto(x - SectionBiomes.PADDING + (cell & 7) * 4, y - SectionBiomes.PADDING + (cell >> 6) * 4,
                    z - SectionBiomes.PADDING + (cell >> 3 & 7) * 4, cellPosition);
                int px = cellPosition[0];
                int py = cellPosition[1];
                int pz = cellPosition[2];
                Snapshot biomeSource = samples.get(SectionPos.asLong(px >> 4, py >> 4, pz >> 4));
                if (biomeSource == null) {
                    return null;
                }
                String biome = biomeSource.biomes[(py & 15) >> 2 << 4 | (pz & 15) >> 2 << 2 | (px & 15) >> 2];
                Integer id = biomeIds.get(biome);
                if (id == null) {
                    id = biomes.size();
                    biomes.add(biome);
                    biomeIds.put(biome, id);
                }
                indices[cell * 2] = (byte) id.intValue();
                indices[cell * 2 + 1] = (byte) (id >> 8);
            }
            return new Capture(states, block, sky, entities.toArray(Brick.BlockEntityCell[]::new),
                new SectionBiomes(biomes, biomes.size() > 1 ? indices : new byte[0]));
        }
    }

    private record Snapshot(WeakReference<LevelChunk> chunk, LevelChunkSection states, boolean outside, boolean air,
                            MinecraftLightSnapshot lighting, Map<Integer, BlockEntitySample> blockEntities, String[] biomes, long bytes) {
        private BlockState state(int cell) {
            return outside ? Blocks.AIR.defaultBlockState() : states.getBlockState(cell & 15, cell >> 8, cell >> 4 & 15);
        }

        private static Snapshot capture(ClientLevel level, LevelChunk chunk, int sectionY) {
            Map<Integer, BlockEntitySample> entities = new HashMap<>();
            String[] biomes = new String[64];
            boolean outside = level.isOutsideBuildHeight(sectionY << 4);
            LevelChunkSection section = chunk.getSection(chunk.getSectionIndex(Math.max(level.getMinY(), Math.min(sectionY << 4, level.getMaxY())))).copy();
            for (Map.Entry<BlockPos, BlockEntity> entry : chunk.getBlockEntities().entrySet()) {
                BlockPos position = entry.getKey();
                if (position.getY() >> 4 != sectionY) {
                    continue;
                }
                BlockEntity entity = entry.getValue();
                String type = BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(entity.getType()).toString();
                BlockEntitySample sample = BlockEntitySanitizer.sanitize(type, entity.saveWithFullMetadata(level.registryAccess()),
                    new BlockEntitySanitizer.Options<>(List.of(type), true, MinecraftBlockEntityTags.INSTANCE));
                if (sample != null) {
                    int cell = (position.getY() & 15) << 8 | (position.getZ() & 15) << 4 | position.getX() & 15;
                    entities.put(cell, sample);
                }
            }
            for (int cell = 0; cell < biomes.length; cell++) {
                biomes[cell] = section.getNoiseBiome(cell & 3, cell >> 4, cell >> 2 & 3).unwrapKey().orElseThrow().identifier().toString();
            }
            MinecraftLightSnapshot light = MinecraftLightSnapshot.capture(level,
                new BlockBox(chunk.getPos().x() << 4, sectionY << 4, chunk.getPos().z() << 4, 16, 16, 16));
            boolean air = outside || section.hasOnlyAir();
            long bytes = SNAPSHOT_BASE_BYTES + SNAPSHOT_LIGHT_BYTES + (air ? 0L : SNAPSHOT_STATE_BYTES);
            for (BlockEntitySample sample : entities.values()) {
                bytes += sample.bytes() + 48L;
            }
            return new Snapshot(new WeakReference<>(chunk), section, outside, air, light, entities, biomes, bytes);
        }
    }
}
