package art.arcane.wormholes.modded.seamless;

import art.arcane.wormholes.modded.mixin.RemoteTrackedEntityAccess;
import art.arcane.optics.crossing.PlaneCrossing;
import art.arcane.optics.frame.OpticTransform;
import art.arcane.optics.math.Box;
import art.arcane.optics.math.CellKeys;
import art.arcane.optics.math.Face;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.plate.ChunkLease;
import art.arcane.wormholes.modded.MinecraftChunkLeasePlatform;
import art.arcane.wormholes.modded.MinecraftPortal;
import art.arcane.wormholes.modded.MinecraftPortalRegistry;
import art.arcane.wormholes.modded.MinecraftProjectionWorldView;
import art.arcane.wormholes.modded.WormholesModRuntime;
import art.arcane.wormholes.modded.clientview.MinecraftPortalEnvironment;
import art.arcane.wormholes.modded.mixin.ProjectionEntityMapAccess;
import art.arcane.wormholes.modded.mixin.SeamlessChunkMapAccess;
import art.arcane.wormholes.modded.mixin.ServerConnectionAccess;
import art.arcane.wormholes.network.client.RemoteViewOptions;
import art.arcane.wormholes.network.client.TravelMessage;
import art.arcane.wormholes.render.client.session.ClientViewTravel;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongList;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundForgetLevelChunkPacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundSetChunkCacheCenterPacket;
import net.minecraft.core.SectionPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ChunkTrackingView;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ThreadedLevelLightEngine;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public final class RemoteRoutes implements AutoCloseable {
    public static final int VIEWER_INTERVAL_TICKS = 10;
    private static final int LINGER_TICKS = RouteStream.FORGET_HYSTERESIS_TICKS;
    private static final int MAX_LEASES_PER_TICK = 16;
    private static final int HANDOVER_TICKS = 40;
    private static final int MAX_NEAR_ROUTES = 16;
    private static final double FULL_RADIUS_BLOCKS = 6.0D;
    private static final int SHRINK_STEP = 2;
    private static final Comparator<Candidate> NEAREST = Comparator.comparingDouble(Candidate::distance);

    private final WormholesModRuntime runtime;
    private final Map<UUID, PlayerRoutes> players = new HashMap<>();
    private final Map<ServerLevel, List<RemoteRoute>> resident = new IdentityHashMap<>();
    private final ArrivalTicketCounts<ServerLevel> arrivals = new ArrivalTicketCounts<>();
    private final IntOpenHashSet seen = new IntOpenHashSet();

    public RemoteRoutes(WormholesModRuntime runtime) {
        this.runtime = Objects.requireNonNull(runtime, "runtime");
    }

    public static List<Candidate> rank(List<Candidate> candidates, int limit) {
        List<Candidate> ranked = new ArrayList<>(candidates);
        ranked.sort(NEAREST);
        return ranked.size() <= limit ? ranked : new ArrayList<>(ranked.subList(0, limit));
    }

    public static int fullRadius(int requestedViewDistance, int serverViewDistance) {
        int view = Math.clamp(requestedViewDistance, 2, Math.max(2, serverViewDistance));
        return Math.min(RouteWindow.MAX_RADIUS, view);
    }

    /** The chunk radius streamed around the arrival: an opening looks smaller in proportion to its distance, and so does what it shows. */
    public static int radius(int full, double distance) {
        if (distance <= FULL_RADIUS_BLOCKS) {
            return full;
        }
        return Math.clamp((long) Math.ceil(full * FULL_RADIUS_BLOCKS / distance), (full + 3) / 4, full);
    }

    /** A window grows at once, but holds its radius against a smaller one until it has {@link #SHRINK_STEP} chunks to give up. */
    static int steadyRadius(int current, int full, double distance) {
        int radius = radius(full, distance);
        return current > radius && current - radius < SHRINK_STEP ? Math.min(current, full) : radius;
    }

    private static int steadyRadius(RemoteRoute route, int full, double distance) {
        return route == null ? radius(full, distance) : steadyRadius(route.window().radius(), full, distance);
    }

    public static double distance(Box area, Vec3d point) {
        double x = point.x() - Math.clamp(point.x(), area.getXa(), area.getXb());
        double y = point.y() - Math.clamp(point.y(), area.getYa(), area.getYb());
        double z = point.z() - Math.clamp(point.z(), area.getZa(), area.getZb());
        return Math.sqrt(x * x + y * y + z * z);
    }

    public static RouteWindow window(Vec3d anchor, int radius) {
        return new RouteWindow((int) Math.floor(anchor.x()) >> 4, (int) Math.floor(anchor.z()) >> 4, radius);
    }

    /**
     * Where a player at {@code feet} lands on crossing: the aperture point nearest them, on their side of the source plane,
     * carried to the destination plane as the crossing itself carries it. The route window centres on this column, which
     * is the one vanilla centres the player's view on after the crossing.
     */
    public static Vec3d arrival(MinecraftPortal source, MinecraftPortal destination, Vec3d feet) {
        if (source.hasPose() || destination.hasPose()) {
            var plane = source.pose();
            Vec3d nearest = plane.point(Math.clamp(plane.u(feet), 0, 1), Math.clamp(plane.v(feet), 0, 1));
            return MinecraftPortalRegistry.affineToward(source, destination).point(nearest);
        }
        Box area = source.getGeometry().getArea();
        Face normal = source.getFrame().getNormal();
        Vec3d nearest = area == null ? feet : new Vec3d(normal.x() == 0 ? Math.clamp(feet.x(), area.getXa(), area.getXb()) : feet.x(),
            normal.y() == 0 ? Math.clamp(feet.y(), area.getYa(), area.getYb()) : feet.y(),
            normal.z() == 0 ? Math.clamp(feet.z(), area.getZa(), area.getZb()) : feet.z());
        return PlaneCrossing.planePoint(source.getFrame(), source.getOrigin(), nearest, destination.getFrame(), destination.getOrigin());
    }

    public static boolean covers(RemoteRoute route, int chunkX, int chunkZ, boolean border) {
        return route.opened() && route.stream().delivered(ChunkPos.pack(chunkX, chunkZ))
            && (border ? route.stream().retained().border(chunkX, chunkZ) : route.stream().retained().contains(chunkX, chunkZ));
    }

    public static Optional<TravelMessage.TravelWorld> travelWorld(ServerLevel level) {
        Optional<ResourceKey<DimensionType>> type = level.dimensionTypeRegistration().unwrapKey();
        if (type.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new TravelMessage.TravelWorld(level.dimension().identifier().toString(), type.get().identifier().toString(),
            BiomeManager.obfuscateSeed(level.getSeed()), level.getServer().getWorldData().isDebugWorld(), level.isFlat(), level.getSeaLevel(), level.getMinY(), level.getHeight()));
    }

    public static HandOverColumn handOverColumn(boolean present, boolean current, boolean sendable) {
        if (!present) {
            return sendable ? HandOverColumn.SEND : HandOverColumn.NONE;
        }
        if (current) {
            return HandOverColumn.HOLD;
        }
        return sendable ? HandOverColumn.REFRESH : HandOverColumn.HOLD_STALE;
    }

    private static Vec3d anchor(MinecraftPortal portal) {
        return portal.hasPose() ? portal.pose().center() : portal.getOrigin();
    }

    public static TravelMessage.RemoteLevelOpen openReturn(ServerLevel origin, MinecraftPortal back, int handle, int radius) {
        TravelMessage.TravelWorld world = travelWorld(origin).orElse(null);
        if (world == null) {
            return null;
        }
        Vec3d anchor = anchor(back);
        RouteWindow window = window(anchor, radius);
        return new TravelMessage.RemoteLevelOpen(handle, world, MinecraftPortalEnvironment.capture(origin, anchor, OpticTransform.IDENTITY,
            origin.isFlat()), window.radius(), new TravelMessage.TravelCoordinate(window.centerX(), window.centerZ()));
    }

    public void update(ServerPlayer player, ClientViewTravel<?> travel, List<Candidate> candidates, long tick) {
        runtime.requireServerThread();
        PlayerRoutes state = state(player, travel);
        state.handover.expire(tick);
        if (state.handedArrival != null && MinecraftChunkLeasePlatform.arrivalLoadedByPlayers(state.handedArrival.level(),
            ChunkPos.getX(state.handedArrival.key()), ChunkPos.getZ(state.handedArrival.key()))) {
            releaseHandedArrival(state);
        }
        RemoteViewOptions config = runtime.configuration().remoteView();
        int full = fullRadius(player.requestedViewDistance(), runtime.server().getPlayerList().getViewDistance());
        Vec3d feet = new Vec3d(player.getX(), player.getY(), player.getZ());
        List<Candidate> nearby = new ArrayList<>(candidates.size());
        List<Candidate> far = new ArrayList<>(candidates.size());
        for (int index = 0; index < candidates.size(); index++) {
            Candidate candidate = candidates.get(index);
            if (candidate.level() == player.level() && window(arrival(candidate.source(), candidate.destination(), feet),
                steadyRadius(state.find(player.getUUID(), candidate), full, candidate.distance())).within(player.getChunkTrackingView())) {
                nearby.add(candidate);
            } else {
                far.add(candidate);
            }
        }
        List<Candidate> ranked = rank(far, config.routes());
        int residents = ranked.size();
        ranked.addAll(rank(nearby, MAX_NEAR_ROUTES));
        expire(state, ranked, tick);
        state.delivery.begin(config, tick);
        for (int index = 0; index < ranked.size(); index++) {
            Candidate candidate = ranked.get(index);
            Vec3d arrival = arrival(candidate.source(), candidate.destination(), feet);
            int centerX = (int) Math.floor(arrival.x()) >> 4;
            int centerZ = (int) Math.floor(arrival.z()) >> 4;
            RemoteRoute route = state.find(player.getUUID(), candidate);
            int radius = steadyRadius(route, full, candidate.distance());
            boolean near = index >= residents;
            if (route == null) {
                RouteWindow window = new RouteWindow(centerX, centerZ, radius);
                RouteWindow retained = radius == full ? window : new RouteWindow(centerX, centerZ, full);
                state.delivery.include(open(state, player, candidate, window, retained, tick, near));
                continue;
            }
            route.anchor(anchor(candidate.destination()));
            RouteWindow retained = route.stream().retained();
            if (!route.window().matches(centerX, centerZ, radius) || !retained.matches(centerX, centerZ, full)) {
                boolean moved = route.window().centerX() != centerX || route.window().centerZ() != centerZ;
                if (!retained.matches(centerX, centerZ, full)) {
                    retained = new RouteWindow(centerX, centerZ, full);
                }
                route.stream().window(radius == full ? retained : new RouteWindow(centerX, centerZ, radius), retained, tick);
                releaseOutside(route);
                route.viewersDirty();
                if (moved && route.opened()) {
                    releaseArrival(route);
                    holdArrival(route);
                    state.sends.send(route, new ClientboundSetChunkCacheCenterPacket(centerX, centerZ));
                }
            }
            if (near && route.resident()) {
                demote(state, route);
            } else if (!near && !route.resident()) {
                promote(state, route);
            }
            state.delivery.include(route);
        }
        straddle(player, ranked);
        for (int index = 0; index < state.routes.size(); index++) {
            RemoteRoute route = state.routes.get(index);
            if (route.resident()) {
                prepare(state, route, tick);
            }
        }
        state.delivery.send(state.routes);
    }

    public RemoteRoute route(UUID player, UUID source) {
        PlayerRoutes state = players.get(player);
        if (state == null) {
            return null;
        }
        for (int index = 0; index < state.routes.size(); index++) {
            RemoteRoute route = state.routes.get(index);
            if (route.sourceId().equals(source) && route.lingerUntil() == Long.MAX_VALUE) {
                return route;
            }
        }
        return null;
    }

    public RoutedSends sends(UUID player) {
        PlayerRoutes state = players.get(player);
        return state == null ? null : state.sends;
    }

    public boolean residentLevel(ServerLevel level) {
        List<RemoteRoute> routes = resident.get(level);
        return routes != null && !routes.isEmpty();
    }

    public List<RemoteRoute> covering(ServerLevel level, int chunkX, int chunkZ, boolean border) {
        List<RemoteRoute> routes = resident.get(level);
        if (routes == null || routes.isEmpty()) {
            return List.of();
        }
        List<RemoteRoute> hits = null;
        for (int index = 0; index < routes.size(); index++) {
            RemoteRoute route = routes.get(index);
            if (!covers(route, chunkX, chunkZ, border)) {
                continue;
            }
            if (hits == null) {
                hits = new ArrayList<>(2);
            }
            hits.add(route);
        }
        return hits == null ? List.of() : hits;
    }

    public void lightChanged(ServerLevel level, LightLayer layer, SectionPos section) {
        List<RemoteRoute> routes = resident.get(level);
        if (routes == null || routes.isEmpty()) {
            return;
        }
        int index = section.y() - level.getLightEngine().getMinLightSection();
        if (!lightSectionInRange(index, level.getLightEngine().getLightSectionCount())) {
            return;
        }
        long key = ChunkPos.pack(section.x(), section.z());
        boolean ticking = ticking(level, key);
        for (int route = 0; route < routes.size(); route++) {
            RemoteRoute remote = routes.get(route);
            if (remote.opened()) {
                remote.stream().lightChanged(key, ticking, layer == LightLayer.SKY, index);
            }
        }
    }

    /** The light engine reports sections outside the level's light range, which vanilla's chunk holder ignores too. */
    static boolean lightSectionInRange(int index, int lightSectionCount) {
        return index >= 0 && index < lightSectionCount;
    }

    public void broadcast(ResourceKey<Level> dimension, Packet<? super ClientGamePacketListener> packet) {
        if (resident.isEmpty()) {
            return;
        }
        for (Map.Entry<ServerLevel, List<RemoteRoute>> entry : resident.entrySet()) {
            if (entry.getKey().dimension() != dimension) {
                continue;
            }
            List<RemoteRoute> routes = entry.getValue();
            for (int index = 0; index < routes.size(); index++) {
                RemoteRoute route = routes.get(index);
                if (route.opened() && route.viewer() != null) {
                    route.viewer().send(packet);
                }
            }
        }
    }

    public boolean ack(UUID player, TravelMessage.RemoteViewAck ack) {
        PlayerRoutes state = players.get(player);
        if (state == null) {
            return false;
        }
        for (int index = 0; index < state.routes.size(); index++) {
            RemoteRoute route = state.routes.get(index);
            if (route.resident() && route.handle() == ack.levelHandle()) {
                route.stream().ack(ack.chunksPerTickHint());
                return true;
            }
        }
        return false;
    }

    public boolean reopen(UUID player, int handle) {
        PlayerRoutes state = players.get(player);
        if (state == null) {
            return false;
        }
        for (int index = 0; index < state.routes.size(); index++) {
            RemoteRoute route = state.routes.get(index);
            if (route.resident() && route.handle() == handle && route.opened()) {
                releaseArrival(route);
                unpairAll(route);
                route.stream().clear();
                route.opened(false);
                route.viewersDirty();
                return true;
            }
        }
        return false;
    }

    public void tickViewers(ServerLevel level, Int2ObjectMap<?> entityMap, long tick) {
        List<RemoteRoute> routes = resident.get(level);
        if (routes == null || routes.isEmpty()) {
            return;
        }
        for (int index = 0; index < routes.size(); index++) {
            RemoteRoute route = routes.get(index);
            if (!route.opened() || !route.viewersDue(tick, VIEWER_INTERVAL_TICKS)) {
                continue;
            }
            ServerPlayer player = runtime.server().getPlayerList().getPlayer(route.playerId());
            PlayerRoutes state = players.get(route.playerId());
            if (player == null || state == null) {
                continue;
            }
            evaluate(level, entityMap, route, player, state.sends);
            route.viewersEvaluated(tick);
        }
    }

    public void columnChanged(ServerLevel level, int chunkX, int chunkZ) {
        runtime.requireServerThread();
        List<RemoteRoute> routes = resident.get(level);
        if (routes == null) {
            return;
        }
        long key = ChunkPos.pack(chunkX, chunkZ);
        for (int index = 0; index < routes.size(); index++) {
            RemoteRoute route = routes.get(index);
            if (route.opened() && route.stream().retained().contains(key)) {
                route.stream().changed(key);
            }
        }
    }

    public void portalRemoved(UUID portal) {
        runtime.requireServerThread();
        for (PlayerRoutes state : players.values()) {
            Iterator<RemoteRoute> iterator = state.routes.iterator();
            while (iterator.hasNext()) {
                RemoteRoute route = iterator.next();
                if (route.sourceId().equals(portal) || route.destinationId().equals(portal)) {
                    retire(state, route, true);
                    iterator.remove();
                }
            }
        }
    }

    public void forget(UUID player, boolean notify) {
        PlayerRoutes state = players.remove(player);
        if (state == null) {
            return;
        }
        ServerPlayer online = runtime.server().getPlayerList().getPlayer(player);
        if (online != null) {
            StraddleTracker.clear(online);
        }
        for (int index = 0; index < state.routes.size(); index++) {
            retire(state, state.routes.get(index), notify);
        }
        state.routes.clear();
        state.handover.close();
        releaseHandedArrival(state);
    }

    @Override
    public void close() {
        for (UUID player : List.copyOf(players.keySet())) {
            forget(player, false);
        }
        for (ServerLevel level : resident.keySet()) {
            if (level instanceof ResidentRoutesHolder holder) {
                holder.wormholesResidentRoutes(false);
            }
        }
        resident.clear();
        arrivals.clear();
    }

    void deliverLanding(RemoteRoute route, TravelMessage.TravelPose pose, long tick) {
        if (route == null || !route.resident()) return;
        PlayerRoutes state = players.get(route.playerId());
        if (state != null && state.routes.contains(route)) {
            state.delivery.landing(route, (int) Math.floor(pose.x()) >> 4, (int) Math.floor(pose.z()) >> 4,
                runtime.configuration().remoteView(), tick);
        }
    }

    public boolean handOver(ServerPlayer player, HandOver handOver, long tick) {
        runtime.requireServerThread();
        SeamlessMove.Events events = runtime.seamlessEvents();
        RemoteRoute forward = handOver.forward();
        if (forward != null && forward.resident()) {
            PlayerRoutes state = players.get(player.getUUID());
            if (state != null) {
                state.handover.hold(forward.takeLeases().values(), tick + HANDOVER_TICKS);
                if (forward.holdsArrival()) {
                    releaseHandedArrival(state);
                    holdArrival(forward.level(), forward.arrival());
                    state.handedArrival = new ArrivalHold(forward.level(), forward.arrival());
                }
            }
            ChunkTrackingView view = forward.window().view();
            player.setChunkTrackingView(view);
            handOverColumns(player, forward, view);
            if (events.watchesChunks()) {
                leaveDeparted(player, handOver, forward.level(), view, events);
                watchDelivered(player, handOver, forward, view, events);
            }
        }
        List<RemoteTrackedEntityAccess> departed = trackedBy(handOver.origin(), player);
        if (forward != null) {
            adoptForward(player, forward, events);
            release(forward);
        }
        RemoteRoute returned = forward != null && forward.resident() && handOver.back() != null
            ? adoptReturn(player, handOver, tick) : null;
        for (int index = 0; index < departed.size(); index++) {
            RemoteTrackedEntityAccess tracked = departed.get(index);
            Entity entity = tracked.wormholesTrackedEntity();
            if (returned != null && entity != player) {
                tracked.wormholesSeenBy().add(returned.viewer());
                returned.paired().add(entity.getId());
            } else {
                entity.stopSeenByPlayer(player);
            }
            if (entity != player) {
                events.entityUntracked(player, entity);
            }
        }
        return returned != null;
    }

    public void abandon(ServerPlayer player, ServerLevel origin, boolean levelChanged) {
        runtime.requireServerThread();
        forget(player.getUUID(), true);
        ((HeldChunkSender) player.connection.chunkSender).wormholesHeldChunks().clear();
        if (!levelChanged) {
            return;
        }
        player.setChunkTrackingView(ChunkTrackingView.EMPTY);
        List<RemoteTrackedEntityAccess> departed = trackedBy(origin, player);
        for (int index = 0; index < departed.size(); index++) {
            departed.get(index).wormholesTrackedEntity().stopSeenByPlayer(player);
        }
    }

    public List<RemoteRoute> routes(UUID player) {
        PlayerRoutes state = players.get(player);
        return state == null ? List.of() : state.routes;
    }

    RemoteRoute adopt(ServerPlayer player, RemoteRoute.Key key, ServerLevel level, Vec3d anchor, RouteWindow window, int handle) {
        PlayerRoutes state = players.get(player.getUUID());
        if (state == null) {
            return null;
        }
        retireDuplicates(state, key);
        RemoteRoute route = new RemoteRoute(key, level, anchor, window, handle);
        route.viewer(new RemoteViewerConnection(player, route, state.sends));
        route.opened(true);
        state.handles.set(handle);
        state.routes.add(route);
        index(route);
        holdArrival(route);
        return route;
    }

    void release(RemoteRoute route) {
        PlayerRoutes state = players.get(route.playerId());
        if (state == null) {
            return;
        }
        if (state.routes.remove(route)) {
            if (route.resident()) {
                unindex(route);
                releaseArrival(route);
                state.handles.clear(route.handle());
            }
            route.close();
        }
    }

    void closeHandle(UUID player, int handle) {
        PlayerRoutes state = players.get(player);
        if (state != null && handle > 0) {
            state.sends.control(new TravelMessage.RemoteLevelClose(handle));
        }
    }

    static StraddleTracker.Endpoint endpoint(MinecraftPortal portal, TravelMessage.DoorCollisionTarget doorCollision) {
        return new StraddleTracker.Endpoint(portal.getGeometry(), portal.getFrame(), portal.getOrigin(), doorCollision);
    }

    private PlayerRoutes state(ServerPlayer player, ClientViewTravel<?> travel) {
        PlayerRoutes state = players.get(player.getUUID());
        if (state != null && state.travel == travel) {
            return state;
        }
        if (state != null) {
            forget(player.getUUID(), false);
        }
        RoutedSends sends = new RoutedSends(RoutedPackets.outbound(((ServerConnectionAccess) player.connection).wormholesConnection(),
            runtime.server().registryAccess()), travel::sendTravel);
        PlayerRoutes created = new PlayerRoutes(travel, sends);
        players.put(player.getUUID(), created);
        return created;
    }

    static Candidate straddled(Box stretched, List<Candidate> ranked) {
        for (int index = 0; index < ranked.size(); index++) {
            Candidate candidate = ranked.get(index);
            // The block-grid straddle tracker must never carve collision at a moved aperture's template.
            if (!candidate.source().hasPose() && !candidate.destination().hasPose()
                && !candidate.source().getDimensionalKind().isManagedEndPortal() && StraddleTracker.qualifies(stretched, candidate.source().getGeometry())) {
                return candidate;
            }
        }
        return null;
    }

    private void straddle(ServerPlayer player, List<Candidate> ranked) {
        Vec3 eye = player.getEyePosition();
        Box stretched = StraddleTracker.stretched(box(player.getBoundingBox()), runtime.portals().observedVelocity(player),
            new Vec3d(player.xo - player.getX(), player.yo - player.getY(), player.zo - player.getZ()));
        Candidate candidate = straddled(stretched, ranked);
        if (candidate == null) {
            StraddleTracker.clear(player);
            return;
        }
        StraddleTracker.track(player, endpoint(candidate.source(), null), endpoint(candidate.destination(), candidate.doorCollision()), candidate.level(),
            new Vec3d(eye.x, eye.y, eye.z), MinecraftPortalRegistry.travelScale(candidate.source(), candidate.destination()));
    }

    private static Box box(AABB box) {
        return new Box(box.minX, box.maxX, box.minY, box.maxY, box.minZ, box.maxZ);
    }

    private void expire(PlayerRoutes state, List<Candidate> ranked, long tick) {
        Iterator<RemoteRoute> iterator = state.routes.iterator();
        while (iterator.hasNext()) {
            RemoteRoute route = iterator.next();
            if (ranked(ranked, route)) {
                route.lingerUntil(Long.MAX_VALUE);
                continue;
            }
            if (route.lingerUntil() == Long.MAX_VALUE) {
                route.lingerUntil(tick + LINGER_TICKS);
            }
            if (tick >= route.lingerUntil()) {
                retire(state, route, true);
                iterator.remove();
            }
        }
    }

    private static boolean ranked(List<Candidate> ranked, RemoteRoute route) {
        for (int index = 0; index < ranked.size(); index++) {
            Candidate candidate = ranked.get(index);
            if (candidate.source().getId().equals(route.sourceId()) && candidate.destination().getId().equals(route.destinationId())
                && candidate.level() == route.level()) {
                return true;
            }
        }
        return false;
    }

    private RemoteRoute open(PlayerRoutes state, ServerPlayer player, Candidate candidate, RouteWindow window, RouteWindow retained, long tick, boolean near) {
        int handle = near ? 0 : state.handles.nextClearBit(1);
        if (handle > TravelMessage.MAX_LEVEL_HANDLE) {
            return null;
        }
        RemoteRoute route = new RemoteRoute(candidate.key(player.getUUID()), candidate.level(), anchor(candidate.destination()), window, handle);
        route.viewer(new RemoteViewerConnection(player, route, state.sends));
        route.stream().window(window, retained, tick);
        state.routes.add(route);
        if (handle > 0) {
            state.handles.set(handle);
            index(route);
        }
        return route;
    }

    private void promote(PlayerRoutes state, RemoteRoute route) {
        int handle = state.handles.nextClearBit(1);
        if (handle > TravelMessage.MAX_LEVEL_HANDLE) {
            return;
        }
        state.handles.set(handle);
        route.stream().clear();
        route.opened(false);
        route.handle(handle);
        route.viewersDirty();
        index(route);
    }

    private void demote(PlayerRoutes state, RemoteRoute route) {
        if (route.opened()) {
            state.sends.control(new TravelMessage.RemoteLevelClose(route.handle()));
            releaseArrival(route);
        }
        unpairAll(route);
        unindex(route);
        releaseLeases(route);
        state.handles.clear(route.handle());
        route.stream().clear();
        route.opened(false);
        route.handle(0);
    }

    private void retireDuplicates(PlayerRoutes state, RemoteRoute.Key key) {
        Iterator<RemoteRoute> iterator = state.routes.iterator();
        while (iterator.hasNext()) {
            RemoteRoute route = iterator.next();
            if (route.sourceId().equals(key.source()) && route.destinationId().equals(key.destination())) {
                retire(state, route, true);
                iterator.remove();
            }
        }
    }

    private void retire(PlayerRoutes state, RemoteRoute route, boolean notify) {
        if (route.resident()) {
            if (notify && route.opened()) {
                state.sends.control(new TravelMessage.RemoteLevelClose(route.handle()));
            }
            if (route.opened()) {
                releaseArrival(route);
            }
            unpairAll(route);
            unindex(route);
            state.handles.clear(route.handle());
        }
        route.close();
    }

    private void prepare(PlayerRoutes state, RemoteRoute route, long tick) {
        ServerLevel level = route.level();
        RouteWindow window = route.window();
        if (!route.opened()) {
            state.sends.control(new TravelMessage.RemoteLevelOpen(route.handle(), travelWorld(level).orElseThrow(),
                MinecraftPortalEnvironment.capture(level, route.anchor(), OpticTransform.IDENTITY, level.isFlat()), window.radius(),
                new TravelMessage.TravelCoordinate(window.centerX(), window.centerZ())));
            state.sends.send(route, new ClientboundSetChunkCacheCenterPacket(window.centerX(), window.centerZ()));
            route.opened(true);
            holdArrival(route);
        }
        LongList forgotten = route.stream().forgets(tick);
        for (int index = 0; index < forgotten.size(); index++) {
            long key = forgotten.getLong(index);
            state.sends.send(route, new ClientboundForgetLevelChunkPacket(ChunkPos.unpack(key)));
            ChunkLease lease = route.leases().remove(key);
            if (lease != null) {
                lease.close();
            }
        }
        retain(route, window);
    }

    static boolean sendable(ServerLevel level, RouteStream stream, long key) {
        var source = level.getChunkSource();
        LevelChunk ready = source.chunkMap.getChunkToSend(key);
        if (ready == null) {
            if (source.getChunkNow(ChunkPos.getX(key), ChunkPos.getZ(key)) == null) {
                return false;
            }
        } else if (!lightSettled(source.chunkMap, source.getLightEngine(), ready.getPos())) {
            return false;
        }
        // Player-ready columns already passed vanilla's send dependencies. Resting columns still
        // need a light barrier, including one started before the chunk became player-ready.
        return stream.lightSettled(key, ready != null,
            pending -> source.getLightEngine().waitForPendingTasks(ChunkPos.getX(pending), ChunkPos.getZ(pending)));
    }

    /** Share a changed column's light wait between ordinary sends and every portal viewer. */
    public static boolean lightSettled(ChunkMap chunkMap, ThreadedLevelLightEngine light, ChunkPos pos) {
        boolean settled = true;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                int x = pos.x() + dx;
                int z = pos.z() + dz;
                ChunkHolder holder = ((SeamlessChunkMapAccess) chunkMap).wormholesVisibleChunk(ChunkPos.pack(x, z));
                if (holder != null && !((LightSettledColumn) holder).wormholesLightSettle().settled(() -> light.waitForPendingTasks(x, z))) {
                    settled = false;
                }
            }
        }
        return settled;
    }

    private void retain(RemoteRoute route, RouteWindow window) {
        int requests = 0;
        LongList keys = window.keys();
        UUID worldId = null;
        int index = route.leaseStart(window);
        for (; index < keys.size() && requests < MAX_LEASES_PER_TICK; index++) {
            long key = keys.getLong(index);
            if (route.leases().containsKey(key)) {
                continue;
            }
            if (worldId == null) {
                worldId = MinecraftProjectionWorldView.worldId(route.level());
            }
            route.leases().put(key, runtime.leases().retain(route.level(), worldId, ChunkPos.getX(key), ChunkPos.getZ(key)));
            requests++;
        }
        route.leasedThrough(window, index);
    }

    static boolean ticking(ServerLevel level, long key) {
        ChunkHolder holder = ((SeamlessChunkMapAccess) level.getChunkSource().chunkMap).wormholesVisibleChunk(key);
        return holder != null && holder.getTickingChunk() != null;
    }

    private void releaseOutside(RemoteRoute route) {
        RouteWindow window = route.window();
        ObjectIterator<Long2ObjectMap.Entry<ChunkLease>> iterator = route.leases().long2ObjectEntrySet().iterator();
        while (iterator.hasNext()) {
            Long2ObjectMap.Entry<ChunkLease> entry = iterator.next();
            long key = entry.getLongKey();
            if (!window.contains(key) && route.stream().revision(key) == 0) {
                entry.getValue().close();
                iterator.remove();
            }
        }
    }

    private void releaseLeases(RemoteRoute route) {
        for (ChunkLease lease : route.leases().values()) {
            lease.close();
        }
        route.leases().clear();
        route.leasedThrough(null, 0);
    }

    private void evaluate(ServerLevel level, Int2ObjectMap<?> entityMap, RemoteRoute route, ServerPlayer player, RoutedSends sends) {
        RouteWindow window = route.window();
        AABB box = new AABB(window.minX() * 16.0D, level.getMinY(), window.minZ() * 16.0D,
            (window.maxX() + 1) * 16.0D, level.getMaxY(), (window.maxZ() + 1) * 16.0D);
        seen.clear();
        for (Entity entity : level.getEntities((Entity) null, box, Entity::isAlive)) {
            if (entityMap.get(entity.getId()) instanceof RemoteTrackedEntityAccess tracked) {
                seen.add(entity.getId());
                RemoteViewer.update(route, tracked, player, sends);
            }
        }
        if (route.paired().isEmpty()) {
            return;
        }
        for (int id : route.paired().toIntArray()) {
            if (seen.contains(id)) {
                continue;
            }
            if (entityMap.get(id) instanceof RemoteTrackedEntityAccess tracked) {
                RemoteViewer.unpair(route, tracked, player, sends, true);
            } else {
                route.paired().remove(id);
            }
        }
    }

    private void unpairAll(RemoteRoute route) {
        if (route.paired().isEmpty() || route.viewer() == null) {
            route.paired().clear();
            return;
        }
        Int2ObjectMap<?> entityMap = ((ProjectionEntityMapAccess) route.level().getChunkSource().chunkMap).wormholesEntityMap();
        ServerPlayer player = route.viewer().getPlayer();
        for (int id : route.paired().toIntArray()) {
            if (entityMap.get(id) instanceof RemoteTrackedEntityAccess tracked && tracked.wormholesSeenBy().remove(route.viewer())) {
                tracked.wormholesTrackedEntity().stopSeenByPlayer(player);
            }
        }
        route.paired().clear();
    }

    private static void handOverColumns(ServerPlayer player, RemoteRoute forward, ChunkTrackingView view) {
        HeldChunks held = ((HeldChunkSender) player.connection.chunkSender).wormholesHeldChunks();
        held.clear();
        long now = System.nanoTime();
        view.forEach(position -> deliverColumn(player, forward, held, position.pack(), now));
    }

    private static void deliverColumn(ServerPlayer player, RemoteRoute forward, HeldChunks held, long key, long now) {
        // getChunkToSend can return a chunk before its readiness callback runs. A late
        // callback must not put an inherited column back in the first-send queue.
        boolean current = forward.stream().delivered(key);
        ServerLevel level = forward.level();
        LevelChunk ready = current ? null : level.getChunkSource().chunkMap.getChunkToSend(key);
        HandOverColumn column = handOverColumn(current || forward.stream().present(key), current, ready != null);
        if (column == HandOverColumn.SEND) {
            player.connection.chunkSender.markChunkPendingToSend(ready);
        } else if (column == HandOverColumn.REFRESH) {
            player.connection.send(new ClientboundLevelChunkWithLightPacket(ready, level.getLightEngine(), null, null));
            held.hold(key, now);
        } else if (column == HandOverColumn.HOLD) {
            held.hold(key, now);
        } else if (column == HandOverColumn.HOLD_STALE) {
            held.holdStale(key, now);
        }
    }

    private List<RemoteTrackedEntityAccess> trackedBy(ServerLevel level, ServerPlayer player) {
        List<RemoteTrackedEntityAccess> tracked = new ArrayList<>();
        for (Object value : ((ProjectionEntityMapAccess) level.getChunkSource().chunkMap).wormholesEntityMap().values()) {
            if (value instanceof RemoteTrackedEntityAccess access && access.wormholesSeenBy().remove(player.connection)) {
                tracked.add(access);
            }
        }
        return tracked;
    }

    private void adoptForward(ServerPlayer player, RemoteRoute forward, SeamlessMove.Events events) {
        if (forward.paired().isEmpty() || forward.viewer() == null) {
            return;
        }
        Int2ObjectMap<?> entityMap = ((ProjectionEntityMapAccess) forward.level().getChunkSource().chunkMap).wormholesEntityMap();
        for (int id : forward.paired().toIntArray()) {
            if (entityMap.get(id) instanceof RemoteTrackedEntityAccess tracked && tracked.wormholesSeenBy().remove(forward.viewer())) {
                tracked.wormholesSeenBy().add(player.connection);
                relayPairingPayloads(tracked, player);
                events.entityTracked(player, tracked.wormholesTrackedEntity());
            }
        }
        forward.paired().clear();
    }

    private static void relayPairingPayloads(RemoteTrackedEntityAccess tracked, ServerPlayer player) {
        List<Packet<? super ClientGamePacketListener>> packets = new ArrayList<>();
        tracked.wormholesServerEntity().sendPairingData(player, packets::add);
        for (int index = 0; index < packets.size(); index++) {
            if (packets.get(index) instanceof ClientboundCustomPayloadPacket payload) {
                player.connection.send(payload);
            }
        }
    }

    private static void leaveDeparted(ServerPlayer player, HandOver handOver, ServerLevel level, ChunkTrackingView view, SeamlessMove.Events events) {
        boolean levelChanged = level != handOver.origin();
        handOver.departedView().forEach(position -> {
            if (levelChanged || !view.contains(position.x(), position.z())) {
                events.chunkUnwatched(new SeamlessMove.ChunkLeave(player, handOver.origin(), position,
                    handOver.departed().sent().contains(position.pack())));
            }
        });
    }

    private static void watchDelivered(ServerPlayer player, HandOver handOver, RemoteRoute forward, ChunkTrackingView view, SeamlessMove.Events events) {
        ServerLevel level = forward.level();
        boolean levelChanged = level != handOver.origin();
        view.forEach(position -> {
            if (!forward.stream().present(position.pack()) || !levelChanged && handOver.departedView().contains(position.x(), position.z())) {
                return;
            }
            LevelChunk chunk = level.getChunkSource().getChunkNow(position.x(), position.z());
            if (chunk != null) {
                events.chunkWatched(player, level, chunk);
            }
        });
    }

    private RemoteRoute adoptReturn(ServerPlayer player, HandOver handOver, long tick) {
        Return back = handOver.back();
        TravelMessage.RemoteLevelOpen open = back.open();
        RouteWindow window = new RouteWindow(open.center().x(), open.center().z(), open.viewRadius());
        RemoteRoute returned = adopt(player, new RemoteRoute.Key(player.getUUID(), back.source().getId(), back.destination().getId()),
            handOver.origin(), anchor(back.destination()), window, open.levelHandle());
        if (returned == null) {
            return null;
        }
        long[] leased = returned.adoptColumns(handOver.departed(),
            key -> handOver.departedView().contains(ChunkPos.getX(key), ChunkPos.getZ(key)), tick);
        ChunkLease[] leases = runtime.leases().retain(returned.level(), MinecraftProjectionWorldView.worldId(returned.level()), leased);
        for (int index = 0; index < leases.length; index++) {
            long chunk = leased[index];
            returned.leases().put(ChunkPos.pack(CellKeys.chunkX(chunk), CellKeys.chunkZ(chunk)), leases[index]);
        }
        PlayerRoutes state = players.get(player.getUUID());
        state.sends.control(open);
        state.sends.send(returned, new ClientboundSetChunkCacheCenterPacket(window.centerX(), window.centerZ()));
        return returned;
    }

    private void index(RemoteRoute route) {
        List<RemoteRoute> routes = resident.computeIfAbsent(route.level(), ignored -> new ArrayList<>(2));
        if (!routes.contains(route)) {
            routes.add(route);
        }
        if (route.level() instanceof ResidentRoutesHolder holder) {
            holder.wormholesResidentRoutes(true);
        }
    }

    private void unindex(RemoteRoute route) {
        List<RemoteRoute> routes = resident.get(route.level());
        if (routes != null && routes.remove(route) && routes.isEmpty()) {
            resident.remove(route.level());
            if (route.level() instanceof ResidentRoutesHolder holder) {
                holder.wormholesResidentRoutes(false);
            }
        }
    }

    private void holdArrival(RemoteRoute route) {
        long key = ChunkPos.pack(route.window().centerX(), route.window().centerZ());
        route.arrivalHeld(key);
        holdArrival(route.level(), key);
    }

    private void holdArrival(ServerLevel level, long key) {
        if (arrivals.hold(level, key)) {
            MinecraftChunkLeasePlatform.holdArrival(level, ChunkPos.getX(key), ChunkPos.getZ(key));
        }
    }

    private void releaseArrival(RemoteRoute route) {
        if (!route.holdsArrival()) {
            return;
        }
        long key = route.arrival();
        route.arrivalReleased();
        releaseArrival(route.level(), key);
    }

    private void releaseArrival(ServerLevel level, long key) {
        if (arrivals.release(level, key)) {
            MinecraftChunkLeasePlatform.releaseArrival(level, ChunkPos.getX(key), ChunkPos.getZ(key));
        }
    }

    /**
     * Ends a handover's hold on the forward route's arrival ticket. Vanilla hands out the player's loading tickets a few
     * columns per tick, so until those reach the arrival, releasing the route's ticket drops the arrival columns out of
     * ticking; their return to ticking resends them and re-adds their entities.
     */
    private void releaseHandedArrival(PlayerRoutes state) {
        if (state.handedArrival != null) {
            releaseArrival(state.handedArrival.level(), state.handedArrival.key());
            state.handedArrival = null;
        }
    }

    public enum HandOverColumn {
        NONE,
        SEND,
        REFRESH,
        HOLD,
        HOLD_STALE
    }

    public record Candidate(MinecraftPortal source, MinecraftPortal destination, ServerLevel level, double distance,
                            TravelMessage.DoorCollisionTarget doorCollision) {
        public Candidate {
            Objects.requireNonNull(source, "source");
            Objects.requireNonNull(destination, "destination");
            Objects.requireNonNull(level, "level");
        }

        public RemoteRoute.Key key(UUID player) {
            return new RemoteRoute.Key(player, source.getId(), destination.getId());
        }
    }

    public record Return(MinecraftPortal source, MinecraftPortal destination, TravelMessage.RemoteLevelOpen open, boolean traversable) {
        public Return {
            Objects.requireNonNull(source, "source");
            Objects.requireNonNull(destination, "destination");
            Objects.requireNonNull(open, "open");
        }
    }

    public record HandOver(RemoteRoute forward, ServerLevel origin, ChunkTrackingView departedView, HeldChunks.Departure departed, Return back) {
        public HandOver {
            Objects.requireNonNull(origin, "origin");
            Objects.requireNonNull(departedView, "departedView");
            Objects.requireNonNull(departed, "departed");
        }
    }

    private record ArrivalHold(ServerLevel level, long key) {
    }

    private static final class PlayerRoutes {
        private final ClientViewTravel<?> travel;
        private final RoutedSends sends;
        private final RouteDelivery delivery;
        private final List<RemoteRoute> routes = new ArrayList<>(4);
        private final BitSet handles = new BitSet(TravelMessage.MAX_LEVEL_HANDLE + 1);
        private final HandoverLeases<ChunkLease> handover = new HandoverLeases<>(ChunkLease::close);
        private ArrivalHold handedArrival;

        private PlayerRoutes(ClientViewTravel<?> travel, RoutedSends sends) {
            this.travel = travel;
            this.sends = sends;
            this.delivery = new RouteDelivery(new RouteDelivery.Packets(sends));
        }

        private RemoteRoute find(UUID player, Candidate candidate) {
            for (int index = 0; index < routes.size(); index++) {
                RemoteRoute route = routes.get(index);
                if (route.level() == candidate.level() && route.playerId().equals(player) && route.sourceId().equals(candidate.source().getId())
                    && route.destinationId().equals(candidate.destination().getId())) {
                    return route;
                }
            }
            return null;
        }
    }
}
