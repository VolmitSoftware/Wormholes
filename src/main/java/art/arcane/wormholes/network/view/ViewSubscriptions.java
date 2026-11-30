package art.arcane.wormholes.network.view;

import art.arcane.optics.math.CellKeys;
import art.arcane.optics.math.Vec3d;
import art.arcane.wormholes.network.NetworkManager;
import art.arcane.wormholes.network.WireCapability;
import art.arcane.wormholes.network.WireMessage;
import org.bukkit.Location;
import org.bukkit.Bukkit;

import art.arcane.optics.light.SkyMath;

import art.arcane.volmlib.util.scheduling.FoliaScheduler;
import art.arcane.wormholes.Wormholes;
import art.arcane.wormholes.network.replication.ChunkReplicationManager;
import art.arcane.wormholes.network.replication.ReplicationStreamKey;
import art.arcane.wormholes.portal.ILocalPortal;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;
import java.util.logging.Logger;

final class ViewSubscriptions {
    private static final long INITIAL_RETRY_DELAY_SECONDS = 1L;
    private static final long MAX_INITIAL_RETRY_DELAY_SECONDS = 60L;

    private final ViewSessionRegistry registry;
    private final ViewTicketRegistry tickets;
    private final ViewTimeDelivery timeDelivery;
    private final ViewBulkPipeline bulkPipeline;
    private final Runnable startTask;
    private final InitialBulkWorkPump initialBulkPump;
    private final Map<InitialSubscriptionProgress, InitialBulkWorkPump.WorkHandle> initialBulkWorkHandles;

    ViewSubscriptions(ViewSessionRegistry registry, ViewTicketRegistry tickets, ViewTimeDelivery timeDelivery,
                      ViewBulkPipeline bulkPipeline, Runnable startTask) {
        this(registry, tickets, timeDelivery, bulkPipeline, startTask,
            (task, delayTicks) -> FoliaScheduler.runAsync(Wormholes.instance, task, delayTicks));
    }

    ViewSubscriptions(ViewSessionRegistry registry, ViewTicketRegistry tickets, ViewTimeDelivery timeDelivery,
                      ViewBulkPipeline bulkPipeline, Runnable startTask,
                      InitialBulkWorkPump.Scheduler asyncScheduler) {
        this.registry = registry;
        this.tickets = tickets;
        this.timeDelivery = timeDelivery;
        this.bulkPipeline = bulkPipeline;
        this.startTask = startTask;
        this.initialBulkPump = new InitialBulkWorkPump(
            asyncScheduler,
            ViewServer.MAX_BULK_SNAPSHOTS_PER_TICK,
            ViewServer.DIRTY_DRAIN_INTERVAL_TICKS,
            ViewSubscriptions::reportInitialBulkPumpFailure
        );
        this.initialBulkWorkHandles = new ConcurrentHashMap<InitialSubscriptionProgress, InitialBulkWorkPump.WorkHandle>();
    }

    void onSubscribe(String peerName, UUID portalId, SessionDemand demand) {
        if (!registry.isActive()) {
            return;
        }
        ILocalPortal portal = servingPortal(portalId);
        if (portal == null) {
            return;
        }
        subscribe(peerName, ViewAnchorSource.portal(portal), demand);
    }

    /**
     * Serves the view a player would have at their last location here. The answer always goes back as a
     * ViewAnchor so the subscriber knows where the stream is centred, or that there is nothing to show.
     */
    void onSubscribePersonal(String peerName, WireMessage.ViewSubscribePersonal request) {
        if (!registry.isActive()) {
            return;
        }
        ILocalPortal portal = servingPortal(request.portalId());
        ViewSession live = registry.get(request.viewId());
        if (portal != null && live != null && live.peers.contains(peerName)) {
            // A repeat request for a stream already running keeps its anchor; the saved position is not read again.
            servePersonal(peerName, request, new ViewAnchorSource(request.viewId(), portal, live.world,
                ViewAnchorSource.shiftedArea(portal, live.portalCenterX, live.portalCenterY, live.portalCenterZ),
                new Vec3d(live.portalCenterX, live.portalCenterY, live.portalCenterZ)));
            return;
        }
        if (portal == null) {
            registry.network().send(peerName, WireMessage.ViewAnchor.missing(request.viewId()));
            return;
        }
        // Reading an offline player's position touches disk, and this runs on the peer link's reader.
        Runnable resolve = () -> {
            Location last = Bukkit.getOfflinePlayer(request.playerId()).getLocation();
            if (last == null || last.getWorld() == null) {
                onUnsubscribe(peerName, request.viewId());
                registry.network().send(peerName, WireMessage.ViewAnchor.missing(request.viewId()));
                return;
            }
            servePersonal(peerName, request, ViewAnchorSource.shifted(request.viewId(), portal, last));
        };
        if (!FoliaScheduler.runAsync(Wormholes.instance, resolve)) {
            registry.network().send(peerName, WireMessage.ViewAnchor.missing(request.viewId()));
        }
    }

    private void servePersonal(String peerName, WireMessage.ViewSubscribePersonal request, ViewAnchorSource source) {
        if (!registry.isActive()) {
            return;
        }
        registry.network().send(peerName, new WireMessage.ViewAnchor(request.viewId(), true,
            source.origin().x(), source.origin().y(), source.origin().z(), null));
        subscribe(peerName, source, SessionDemand.of(request.meshDistance(), request.demand()));
    }

    private static ILocalPortal servingPortal(UUID portalId) {
        ILocalPortal portal = Wormholes.portalManager == null ? null : Wormholes.portalManager.getLocalPortal(portalId);
        return portal == null || portal.getStructure() == null || portal.getStructure().getWorld() == null ? null : portal;
    }

    private void subscribe(String peerName, ViewAnchorSource source, SessionDemand demand) {
        UUID portalId = source.id();
        ViewSession previous = registry.get(portalId);
        Map<String, SessionDemand> demands = previous == null ? new HashMap<>() : new HashMap<>(previous.peerDemands);
        demands.put(peerName, demand.capMesh(source.world().getViewDistance() * 16));
        SessionDemand effective = SessionDemand.union(demands.values());
        List<String> retainedPeers = List.of();
        if (previous != null && (!effective.equals(previous.demand) || !source.matches(previous))) {
            retainedPeers = List.copyOf(previous.peers);
            cancelInitialSubscriptions(previous);
            registry.unsubscribeSessionReplication(previous);
            registry.remove(portalId, previous);
            tickets.releaseSessionTickets(previous);
        }
        ViewSession session = registry.openSession(source, effective);
        session.peerDemands.putAll(demands);
        tickets.retainSessionTickets(session);
        for (String retained : retainedPeers) {
            session.peers.add(retained);
            announceBox(session, retained);
            startInitialSubscription(session, retained);
        }
        boolean peerAdded = session.peers.add(peerName);
        announceBox(session, peerName);
        if (!peerAdded && session.initialSubscriptionProgress.containsKey(peerName)) {
            startTask.run();
            return;
        }
        if (!peerAdded) {
            bulkPipeline.sendBulkCompleteWithRetry(session, peerName);
            startTask.run();
            return;
        }
        startInitialSubscription(session, peerName);
        startTask.run();
    }

    /** Tells a subscriber the box its stream now covers so it can drop terrain it no longer receives. */
    private void announceBox(ViewSession session, String peerName) {
        NetworkManager network = registry.network();
        if (!network.peerSupports(peerName, WireCapability.VIEW_DEMAND) || !network.peerSupports(peerName, WireCapability.VIEW_PERSONAL)) {
            return;
        }
        network.send(peerName, new WireMessage.ViewAnchor(session.portalId, true,
            session.portalCenterX, session.portalCenterY, session.portalCenterZ, session.box));
    }

    private void startInitialSubscription(ViewSession session, String peerName) {
        int totalColumns = session.columns.size();
        if (totalColumns == 0) {
            bulkPipeline.sendBulkCompleteWithRetry(session, peerName);
            return;
        }
        InitialSubscriptionProgress progress = new InitialSubscriptionProgress(
            totalColumns,
            completed -> completeInitialSubscription(session, peerName, completed),
            failed -> failInitialSubscription(session, peerName, failed)
        );
        if (session.initialSubscriptionProgress.putIfAbsent(peerName, progress) != null) {
            return;
        }
        if (!isCurrent(session, peerName, progress)) {
            cancelInitialSubscription(session, peerName);
            return;
        }
        ChunkReplicationManager replication = registry.replication();
        session.sentProfiles.clear();
        session.sendStates.remove(peerName);
        session.lastSentPresentIds.remove(peerName);
        session.lastPeerSideband.remove(peerName);
        int initialSkyDarken = SkyMath.computeSkyDarken(session.world.getTime());
        session.timeDeliveryStates.put(peerName, new ViewServer.TimeDeliveryState(initialSkyDarken));
        timeDelivery.queue(session, peerName, initialSkyDarken, session.world.hasStorm(), session.world.isThundering());
        for (long[] column : session.columns) {
            long chunkKey = CellKeys.chunkKey((int) column[0], (int) column[1]);
            replication.subscribe(peerName, session.subscriptionId, session.world.getUID(), session.streamFor(chunkKey));
        }
        if (!isCurrent(session, peerName, progress)) {
            replication.unsubscribeAll(peerName, session.subscriptionId, session.streamKeys);
            cancelInitialSubscription(session, peerName);
            return;
        }
        InitialBulkWorkPump.WorkHandle handle = initialBulkPump.enqueue(
            new InitialBulkWork(session, peerName, progress),
            created -> initialBulkWorkHandles.put(progress, created));
        if (handle == null) {
            progress.fail();
            return;
        }
        if (!isCurrent(session, peerName, progress)) {
            cancelInitialWork(progress);
        }
    }

    void onUnsubscribe(String peerName, UUID portalId) {
        ViewSession session = registry.get(portalId);
        if (session == null) {
            return;
        }
        cancelInitialSubscription(session, peerName);
        ChunkReplicationManager replication = registry.replication();
        replication.unsubscribeAll(peerName, session.subscriptionId, session.streamKeys);
        session.peers.remove(peerName);
        session.peerDemands.remove(peerName);
        session.initialSubscriptionFailures.remove(peerName);
        session.sendStates.remove(peerName);
        session.lastSentPresentIds.remove(peerName);
        session.lastPeerSideband.remove(peerName);
        session.timeDeliveryStates.remove(peerName);
        if (session.peers.isEmpty()) {
            registry.remove(portalId);
            tickets.releaseSessionTickets(session);
        } else if (!session.personal()) {
            Map.Entry<String, SessionDemand> remaining = session.peerDemands.entrySet().iterator().next();
            onSubscribe(remaining.getKey(), portalId, remaining.getValue());
        }
    }

    void onPeerDisconnected(String peerName) {
        for (ViewSession session : registry.sessions()) {
            onUnsubscribe(peerName, session.portalId);
        }
    }

    void refreshPortal(ILocalPortal portal) {
        if (portal == null || portal.getId() == null) {
            return;
        }
        ViewSession removed = registry.get(portal.getId());
        Map<String, SessionDemand> demands = removed == null ? Map.of() : Map.copyOf(removed.peerDemands);
        List<String> peers = new ArrayList<>();
        if (removed != null) {
            peers.addAll(removed.peers);
            cancelInitialSubscriptions(removed);
            registry.unsubscribeSessionReplication(removed);
            registry.remove(portal.getId(), removed);
            tickets.releaseSessionTickets(removed);
        }
        tickets.releaseGatewayTicket(portal.getId());
        if (ViewTicketRegistry.isTicketedGateway(portal)) {
            tickets.retainGatewayTickets(portal);
        }
        for (String peer : peers) {
            onSubscribe(peer, portal.getId(), demands.getOrDefault(peer, SessionDemand.FULL));
        }
    }

    void shutdown() {
        registry.deactivate();
        initialBulkPump.close();
        registry.replication().setBulkRetryListener(null);
        for (ViewSession session : registry.sessions()) {
            cancelInitialSubscriptions(session);
            registry.unsubscribeSessionReplication(session);
            tickets.releaseSessionTickets(session);
        }
        registry.clear();
        initialBulkWorkHandles.clear();
        bulkPipeline.clear();
        tickets.releaseAllGatewayTickets();
    }

    private void completeInitialSubscription(ViewSession session, String peerName,
                                             InitialSubscriptionProgress progress) {
        if (!session.initialSubscriptionProgress.remove(peerName, progress)) {
            return;
        }
        cancelInitialWork(progress);
        session.initialSubscriptionFailures.remove(peerName);
        if (!registry.isSessionPeerActive(session, peerName)) {
            return;
        }
        bulkPipeline.sendBulkCompleteWithRetry(session, peerName);
    }

    private void failInitialSubscription(ViewSession session, String peerName,
                                         InitialSubscriptionProgress progress) {
        if (!session.initialSubscriptionProgress.remove(peerName, progress)) {
            return;
        }
        cancelInitialWork(progress);
        ChunkReplicationManager replication = registry.replication();
        for (ReplicationStreamKey stream : session.streamKeys) {
            replication.requestResync(peerName, stream);
        }
        if (!registry.isSessionPeerActive(session, peerName)) {
            return;
        }
        int failures = session.initialSubscriptionFailures.merge(peerName, Integer.valueOf(1), Integer::sum).intValue();
        long delaySeconds = Math.min(MAX_INITIAL_RETRY_DELAY_SECONDS, INITIAL_RETRY_DELAY_SECONDS << Math.min(failures - 1, 6));
        CompletableFuture.delayedExecutor(delaySeconds, TimeUnit.SECONDS).execute(
            () -> startInitialSubscription(session, peerName));
    }

    private boolean isCurrent(ViewSession session, String peerName, InitialSubscriptionProgress progress) {
        return registry.isSessionPeerActive(session, peerName)
            && session.initialSubscriptionProgress.get(peerName) == progress;
    }

    private void cancelInitialSubscription(ViewSession session, String peerName) {
        InitialSubscriptionProgress progress = session.initialSubscriptionProgress.remove(peerName);
        if (progress != null) {
            cancelInitialWork(progress);
            progress.cancel();
        }
    }

    private void cancelInitialSubscriptions(ViewSession session) {
        List<InitialSubscriptionProgress> progresses = new ArrayList<InitialSubscriptionProgress>(
            session.initialSubscriptionProgress.values());
        session.initialSubscriptionProgress.clear();
        for (InitialSubscriptionProgress progress : progresses) {
            cancelInitialWork(progress);
            progress.cancel();
        }
    }

    private void cancelInitialWork(InitialSubscriptionProgress progress) {
        InitialBulkWorkPump.WorkHandle handle = initialBulkWorkHandles.remove(progress);
        initialBulkPump.cancel(handle);
    }

    private static void reportInitialBulkPumpFailure(Throwable failure) {
        if (Wormholes.instance == null) {
            Logger.getLogger("Wormholes").log(Level.SEVERE,
                "[Wormholes] Could not retire rejected initial gateway view work", failure);
            return;
        }
        Wormholes.instance.getLogger().log(Level.SEVERE,
            "Could not retire rejected initial gateway view work", failure);
    }

    private final class InitialBulkWork implements InitialBulkWorkPump.Work {
        private final ViewSession session;
        private final String peerName;
        private final InitialSubscriptionProgress progress;
        private final AtomicInteger inFlight = new AtomicInteger();

        private int nextColumn;

        private InitialBulkWork(ViewSession session, String peerName, InitialSubscriptionProgress progress) {
            this.session = session;
            this.peerName = peerName;
            this.progress = progress;
        }

        @Override
        public boolean runNext() {
            if (!isCurrent(session, peerName, progress) || nextColumn >= session.columns.size()) {
                return false;
            }
            if (inFlight.get() >= ViewServer.MAX_BULKS_IN_FLIGHT || registry.network().dataBacklogged(peerName)) {
                return true;
            }
            long[] column = session.columns.get(nextColumn++);
            int chunkX = (int) column[0];
            int chunkZ = (int) column[1];
            inFlight.incrementAndGet();
            bulkPipeline.sendInitialBulkWithRetry(session, peerName, chunkX, chunkZ)
                .whenComplete((accepted, error) -> {
                    inFlight.decrementAndGet();
                    progress.complete(accepted, error);
                });
            return nextColumn < session.columns.size() && isCurrent(session, peerName, progress);
        }

        @Override
        public void reject(Throwable failure) {
            if (failure != null && Wormholes.instance != null) {
                Wormholes.instance.getLogger().log(Level.WARNING,
                    "Could not dispatch an initial gateway view bulk for " + peerName, failure);
            }
            progress.fail();
        }
    }
}
