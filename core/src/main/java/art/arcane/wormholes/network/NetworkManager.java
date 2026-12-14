package art.arcane.wormholes.network;

import art.arcane.volmlib.util.crypto.Ed25519;
import art.arcane.wormholes.config.toml.NetworkConfig;
import art.arcane.wormholes.util.JsonDocuments;
import art.arcane.wormholes.network.mesh.DirectoryCache;
import art.arcane.wormholes.network.mesh.DrainMode;
import art.arcane.wormholes.network.mesh.LoadBeaconService;
import art.arcane.wormholes.network.mesh.MeshHandlers;
import art.arcane.wormholes.network.mesh.MeshMemberTable;
import art.arcane.wormholes.network.mesh.PeerAnnounce;
import art.arcane.wormholes.network.mesh.PeerAnnouncer;
import art.arcane.wormholes.network.mesh.PeerLoadTable;
import art.arcane.wormholes.network.mesh.PeerQuarantineStore;
import art.arcane.wormholes.network.mesh.PeerTombstone;
import art.arcane.wormholes.network.mesh.PluginVersionPolicy;
import art.arcane.wormholes.network.mesh.TombstoneService;
import art.arcane.wormholes.network.replication.ChunkReplicationManager;
import art.arcane.wormholes.network.replication.HashProbeScheduler;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Path;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.logging.Level;
import java.util.logging.Logger;

public class NetworkManager implements PeerConnection.Listener, PeerConnection.CompressionProvider, PeerMessageSender {
    public static final long PLAYER_ENDPOINT_TIMEOUT_MILLIS = 7_000L;
    public record PeerStatus(String name, String address, String state, boolean dialer, long rttMillis, long lastInboundAgeMillis, String lastError) {
    }

    public record PeerSnapshot(String name, String transport, String remoteAddress, String compressionMode,
                               int dictVersion, String dictHashHex, long lastInboundAgeMillis, long rttMillis,
                               boolean handshakeComplete, boolean disconnected) {
    }

    public record DebugSnapshot(long rawWriteQueueFrames, long sidebandQueuedBytes, long sidebandQueuedCount,
                                long sidebandDroppedBytes, long sidebandDroppedCount) {
    }

    private static final int RAW_DATA_BACKLOG_FRAMES = 32;
    private static final long SIDEBAND_BACKLOG_BYTES = 1024L * 1024L;
    private static final long KEEPALIVE_INTERVAL_MS = 5_000L;
    private static final long ANNOUNCE_TICK_MS = 1_000L;
    private static final long STATUS_BRIDGE_INTERVAL_MS = 600L;
    private static final long STATUS_BRIDGE_FAST_INTERVAL_MS = 75L;
    private static final long STATUS_BRIDGE_FAIL_BACKOFF_MS = 5_000L;
    private static final long STATUS_RESPONSE_ACK_TTL_MS = 30_000L;
    static final long STATUS_REQUEST_RETRY_TTL_MS = 30_000L;
    private static final int STATUS_NONCE_WINDOW_CAPACITY = 256;
    private static final int STATUS_BRIDGE_FRAME_BUDGET_BYTES = 20_000;
    static final int STATUS_BRIDGE_REQUEST_BUDGET_MIN_BYTES = 4_000;
    static final int STATUS_BRIDGE_REQUEST_BUDGET_MAX_BYTES = 20_000;
    private static final int STATUS_BRIDGE_MAX_CONTINUATIONS = 32;

    private final Logger logger;
    private final int gamePort;
    private final NetworkIdentity identity;
    final MinecraftStatusBridge statusBridge;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final Object lifecycleGate = new Object();
    private final ThreadLocal<Integer> lifecycleAdmissionDepth = ThreadLocal.withInitial(() -> 0);
    private final PeerLinkRegistry links = new PeerLinkRegistry();
    private final InboundLanes inboundLanes = new InboundLanes();
    private final ConcurrentHashMap<String, Long> statusPeerCapabilities = new ConcurrentHashMap<>();
    private final PeerDirectory directory;
    private final PeerTrustGate trust;
    private final PeerQuarantineStore quarantine;
    private final TombstoneService tombstones;
    private final MeshHandlers mesh;
    private final PeerAnnouncer announcer;
    private final PeerLoadTable loads = new PeerLoadTable();
    private final DrainMode drain;
    private final LoadBeaconService beacons;
    private final DirectoryCache directoryCache;
    private final PeerDialer dialer;
    private final PeerListener listener;
    private final SidebandQueue sideband;
    private final SidebandFragmenter fragmenter;
    private final SidebandPresence presence;
    private final DictionaryExchange dictionary;
    private final RelayRouter relay;
    private final NetworkStatusReporter reporter;
    final Map<String, PendingStatusRequest> pendingStatusRequests = new ConcurrentHashMap<>();
    private final Map<String, PendingStatusResponse> pendingStatusResponses = new ConcurrentHashMap<>();
    private final Map<String, Long> statusResponseAckNonces = new ConcurrentHashMap<>();
    private final Map<String, NonceWindow> statusRequestNonces = new ConcurrentHashMap<>();
    private final Map<String, NonceWindow> statusResponseNonces = new ConcurrentHashMap<>();
    private final Map<String, Object> statusPeerGates = new ConcurrentHashMap<>();
    final Map<String, Long> nextStatusAttempt = new ConcurrentHashMap<>();
    private final Set<String> statusPollFailing = ConcurrentHashMap.newKeySet();
    private final Set<String> reducedCapabilityLogged = ConcurrentHashMap.newKeySet();
    final Set<String> statusPollInFlight = ConcurrentHashMap.newKeySet();
    private final ChunkReplicationManager replicationManager;
    private final HashProbeScheduler hashProbeScheduler;

    private volatile NetworkConfig config;
    private volatile String gameBindHost = "";
    private volatile ClientEndpointRoutes clientEndpointRoutes;
    private volatile BiConsumer<String, WireMessage> messageSink;
    private volatile BiConsumer<String, Boolean> peerStateSink;
    private volatile ScheduledExecutorService scheduler;
    private volatile ScheduledFuture<?> dictionaryRetrainTask;
    private volatile long scheduledDictionaryRetrainSec;
    private volatile ExecutorService statusPollExecutor;
    private volatile int connectedPeers;
    private volatile long lifecycleGeneration;
    private int lifecycleAdmissions;
    private boolean lifecycleCleanupPending;
    private boolean lifecycleCleanupRunning;
    private Thread lifecycleCleanupThread;

    public NetworkManager(Logger logger, Options options) {
        NetworkConfig config = options.config();
        String mcVersion = options.mcVersion();
        String pluginVersion = options.pluginVersion();
        int gamePort = options.gamePort();
        Path dataDirectory = options.dataDirectory();
        config.normalizeRuntimeBounds();
        this.logger = logger;
        this.config = config;
        this.clientEndpointRoutes = new ClientEndpointRoutes(config.clientRoutes);
        this.gamePort = gamePort;
        this.dictionary = new DictionaryExchange(this, logger, dataDirectory, config);
        this.fragmenter = new SidebandFragmenter(this, logger);
        this.sideband = new SidebandQueue(this, logger);
        this.presence = new SidebandPresence();
        this.relay = new RelayRouter(this, logger);
        this.reporter = new NetworkStatusReporter(this);
        this.dialer = new PeerDialer(this, dataDirectory);
        this.listener = new PeerListener(this, logger, config.listenPort);
        try {
            this.identity = new NetworkIdentity(this, logger, IdentityStore.loadOrCreate(dataDirectory), mcVersion, pluginVersion);
            this.quarantine = PeerQuarantineStore.loadOrCreate(dataDirectory);
            this.tombstones = TombstoneService.loadOrCreate(dataDirectory);
            this.trust = new PeerTrustGate(this, logger, PeerTrustStore.loadOrCreate(dataDirectory), quarantine, tombstones);
            this.directory = new PeerDirectory(this, logger, PeerRouteStore.loadOrCreate(dataDirectory));
            this.mesh = new MeshHandlers(this, logger, quarantine, tombstones, MeshMemberTable.loadOrCreate(dataDirectory), loads);
            this.announcer = new PeerAnnouncer(this, logger, dataDirectory, System::currentTimeMillis);
            this.drain = DrainMode.loadOrCreate(dataDirectory);
            this.beacons = new LoadBeaconService(this, logger, drain, System::currentTimeMillis);
            this.directoryCache = DirectoryCache.loadOrCreate(dataDirectory, options.documents());
            this.statusBridge = new MinecraftStatusBridge(this, new MinecraftStatusBridge.Protocol(options.documents(), options.gameProtocolVersion()));
        } catch (IOException e) {
            throw new IllegalStateException("Could not initialize Wormholes network identity", e);
        }
        this.replicationManager = new ChunkReplicationManager(this, new ChunkReplicationManager.ReplicationConfig(config.replication == null ? 4096L : config.replication.maxQueuedDiffsPerPeer));
        this.hashProbeScheduler = new HashProbeScheduler(this, replicationManager);
        if (config.replication != null) {
            this.hashProbeScheduler.configure(config.replication.hashProbeIntervalSec, config.replication.hashProbeChunksPerTick);
        }
    }

    public NetworkConfig activeConfig() {
        return config;
    }

    /** Pinned public key for a trusted peer, or null. */
    public byte[] trustedKey(String peerName) {
        return trust.key(peerName);
    }

    /** Pins (or replaces) a peer's key without touching quarantine or tombstones; used by accepted introductions. */
    public void trustKey(String peerName, byte[] publicKey) {
        trust.trustKey(peerName, publicKey);
    }

    int gamePort() {
        return gamePort;
    }

    String gameBindHost() {
        return gameBindHost;
    }

    public void setGameBindHost(String host) {
        synchronized (lifecycleGate) {
            if (running.get()) {
                throw new IllegalStateException("Game bind host must be set before the network starts");
            }
            String bindHost = host == null ? "" : host.trim();
            InetAddress address = GameEndpoint.literal(bindHost);
            gameBindHost = bindHost.isEmpty() || (address != null && address.isAnyLocalAddress())
                ? "" : new GameEndpoint(bindHost, gamePort).host();
        }
    }

    PeerLinkRegistry links() {
        return links;
    }

    PeerDirectory directory() {
        return directory;
    }

    PeerTrustGate trust() {
        return trust;
    }

    public PeerQuarantineStore quarantine() {
        return quarantine;
    }

    public TombstoneService tombstones() {
        return tombstones;
    }

    public MeshMemberTable members() {
        return mesh.members();
    }

    public MeshHandlers mesh() {
        return mesh;
    }

    /** Signed self-advertisement for the federation flood. */
    public PeerAnnounce buildAnnounce(long epoch, long nowMillis) {
        LocalIdentity local = identity.snapshot();
        return new PeerAnnounce(local.serverName(), WireCodec.PROTOCOL_VERSION, local.pluginVersion(), local.advertiseHost() == null ? "" : local.advertiseHost(), local.wormholePort(),
            local.gameEndpoint(), local.privateGameEndpoint(), local.publicKey(), epoch, local.capabilities(), nowMillis, new byte[0])
            .signWith(local.privateKey());
    }

    /** Tombstone for another member, signed by this server's identity. */
    public PeerTombstone buildTombstone(String name, long epoch, byte[] publicKey, long nowMillis) {
        return new PeerTombstone(name, epoch, publicKey, nowMillis, new byte[0]).signWith(identity.privateKey());
    }

    PeerDialer dialer() {
        return dialer;
    }

    PeerListener listener() {
        return listener;
    }

    SidebandQueue sideband() {
        return sideband;
    }

    SidebandFragmenter fragmenter() {
        return fragmenter;
    }

    SidebandPresence presence() {
        return presence;
    }

    RelayRouter relay() {
        return relay;
    }

    public ChunkReplicationManager getReplicationManager() {
        return replicationManager;
    }

    public HashProbeScheduler getHashProbeScheduler() {
        return hashProbeScheduler;
    }

    @Override
    public WireCompression compression() {
        return dictionary.compression();
    }

    @Override
    public boolean compressionEnabled() {
        return dictionary.compressionEnabled();
    }

    @Override
    public CompressionDictionary currentDictionary() {
        return dictionary.currentDictionary();
    }

    @Override
    public void recordDictionarySample(WireMessageType type, byte[] payload) {
        dictionary.recordSample(type, payload);
    }

    @Override
    public void onDictionaryNegotiated(PeerConnection connection, int dictVersion) {
        dictionary.onDictionaryNegotiated(connection, dictVersion);
    }

    public String getAdvertiseHost() {
        return identity.advertiseHost();
    }

    public String getResolvedPublicHost() {
        return identity.resolvedPublicHost();
    }

    public int getBoundListenPort() {
        int bound = listener.boundPort();
        if (bound > 0) {
            return bound;
        }
        return config.listenPort;
    }

    public String getLocalName() {
        return identity.localName();
    }

    PrivateKey identityPrivateKey() {
        return identity.privateKey();
    }

    PublicKey identityPublicKey() {
        return identity.verificationKey();
    }

    public String getPublicKey() {
        return identity.publicKey();
    }

    public String getPublicKeyFingerprint() {
        return identity.fingerprint();
    }

    public void setInferredAdvertiseHost(String host) {
        identity.setInferredAdvertiseHost(host);
    }

    /** Explicit operator trust (code import): also clears any quarantine entry and tombstone for the name. */
    public void trustPeer(String peerName, String publicKey) {
        trust.trustPeer(peerName, publicKey);
        quarantine.remove(peerName);
        tombstones.clear(peerName);
    }

    /**
     * Trust for a peer this server was told about rather than one an operator typed in: the proxy
     * roster. A tombstone still blocks the name for its TTL and an existing trusted key is never
     * replaced, so only an operator can re-admit a removed peer or accept a key change.
     */
    public boolean trustIntroducedPeer(String peerName, String publicKey) {
        return trust.trustIntroduced(peerName, publicKey);
    }

    public void savePeer(NetworkConfig.PeerEntry peer) {
        if (peer == null || peer.name == null || peer.name.isBlank()) {
            return;
        }
        directory.store(peer);
        dialer.resetDialState(peer.name);
    }

    public boolean removePeer(String name) {
        if (name == null || name.isBlank()) {
            return false;
        }
        PeerConnection connection = links.ready(name);
        if (connection != null) {
            connection.closeAfterFlush("peer removed");
        }
        boolean removed = directory.remove(name);
        removed |= trust.forgetPeer(name);
        presence.forget(name);
        dialer.resetDialState(name);
        mesh.forget(name);
        loads.forget(name);
        relay.forgetPeer(name);
        return removed;
    }

    /**
     * Network-wide removal: floods a signed tombstone for the peer's trusted key to every other member,
     * hands one to the peer itself so it forgets this server too, then forgets it locally. A peer
     * without a trusted key is only removed locally.
     */
    public boolean tombstone(String name) {
        if (name == null || name.isBlank()) {
            return false;
        }
        byte[] key = trust.key(name);
        if (key == null) {
            return removePeer(name);
        }
        long now = System.currentTimeMillis();
        PeerTombstone tombstone = buildTombstone(name, mesh.members().epochOf(name, 0L), key, now);
        tombstones.record(tombstone);
        WireMessage.PeerTombstoneMessage message = new WireMessage.PeerTombstoneMessage(tombstone);
        for (NetworkConfig.PeerEntry peer : directory.known()) {
            if (!peer.name.equals(name)) {
                send(peer.name, message);
            }
        }
        PeerConnection link = links.ready(name);
        if (link != null) {
            link.send(message);
        }
        logger.info("net: removed peer " + name + " network-wide (epoch " + tombstone.epoch() + ")");
        return removePeer(name);
    }

    public PeerAnnouncer announcer() {
        return announcer;
    }

    public PeerLoadTable loads() {
        return loads;
    }

    public DrainMode drain() {
        return drain;
    }

    public LoadBeaconService beacons() {
        return beacons;
    }

    public DirectoryCache directoryCache() {
        return directoryCache;
    }

    public List<NetworkConfig.PeerEntry> peers() {
        return directory.known();
    }

    public String getListenAddress() {
        return "all interfaces:" + getBoundListenPort();
    }

    public void setMessageSink(BiConsumer<String, WireMessage> sink) {
        this.messageSink = sink;
    }

    public void setPeerStateSink(BiConsumer<String, Boolean> sink) {
        this.peerStateSink = sink;
    }

    public MinecraftStatusBridge statusBridge() {
        return statusBridge;
    }

    public void start() {
        boolean interrupted = false;
        synchronized (lifecycleGate) {
            if (lifecycleCleanupRunning && lifecycleCleanupThread == Thread.currentThread()) {
                return;
            }
            if (lifecycleAdmissionDepth.get() > 0 && (lifecycleCleanupPending || lifecycleCleanupRunning)) {
                return;
            }
            while (lifecycleCleanupPending || lifecycleCleanupRunning) {
                try {
                    lifecycleGate.wait();
                } catch (InterruptedException waitInterrupted) {
                    interrupted = true;
                }
            }
            NetworkConfig active = config;
            if (!active.enabled) {
                restoreInterrupt(interrupted);
                return;
            }
            if (!running.compareAndSet(false, true)) {
                restoreInterrupt(interrupted);
                return;
            }
            lifecycleGeneration++;

            if (active.listenEnabled) {
                listener.bind(active);
            }

            statusPollExecutor = Executors.newCachedThreadPool(Thread.ofVirtual().name("Wormholes-Net-Status-", 0).factory());
            ScheduledExecutorService executor = Executors.newScheduledThreadPool(3, runnable -> {
                Thread thread = new Thread(runnable, "Wormholes-Net-Timer");
                thread.setDaemon(true);
                return thread;
            });
            executor.scheduleWithFixedDelay(dialer::scan, 250L, PeerDialer.SCAN_INTERVAL_MS, TimeUnit.MILLISECONDS);
            executor.scheduleWithFixedDelay(this::pollStatusBridges, 300L, STATUS_BRIDGE_FAST_INTERVAL_MS, TimeUnit.MILLISECONDS);
            executor.scheduleWithFixedDelay(this::keepalive, KEEPALIVE_INTERVAL_MS, KEEPALIVE_INTERVAL_MS, TimeUnit.MILLISECONDS);
            announcer.start();
            executor.scheduleWithFixedDelay(announcer::tickSafely, ANNOUNCE_TICK_MS, ANNOUNCE_TICK_MS, TimeUnit.MILLISECONDS);
            executor.scheduleWithFixedDelay(beacons::tickSafely, ANNOUNCE_TICK_MS, ANNOUNCE_TICK_MS, TimeUnit.MILLISECONDS);
            scheduler = executor;
            scheduleDictionaryRetrain(executor, retrainIntervalSec(active));

            dictionary.loadPersisted(active);
            tombstones.prune(System.currentTimeMillis(), MeshHandlers.tombstoneTtlMillis(active.mesh));
            hashProbeScheduler.start();
            identity.resolvePublicHostAsync();

            int peerCount = directory.known().size();
            if (active.listenEnabled && listener.isRawListening()) {
                logger.info("net: " + getLocalName() + " listening on " + getListenAddress() + " (" + peerCount + " peer" + (peerCount == 1 ? "" : "s") + ")");
            } else if (active.listenEnabled) {
                logger.info("net: " + getLocalName() + " running sideband-only over game port " + gamePort + " (" + peerCount + " peer" + (peerCount == 1 ? "" : "s") + ")");
            } else {
                logger.info("net: " + getLocalName() + " running outbound-only (" + peerCount + " peer" + (peerCount == 1 ? "" : "s") + ")");
            }
        }
        restoreInterrupt(interrupted);
    }

    public void stop() {
        boolean cleanup = false;
        boolean interrupted = false;
        synchronized (lifecycleGate) {
            if (running.compareAndSet(true, false)) {
                lifecycleGeneration++;
                lifecycleCleanupPending = true;
            }
            if (lifecycleAdmissionDepth.get() > 0) {
                return;
            }
            if (lifecycleCleanupRunning && lifecycleCleanupThread == Thread.currentThread()) {
                return;
            }
            while (lifecycleAdmissions > 0 || lifecycleCleanupRunning) {
                try {
                    lifecycleGate.wait();
                } catch (InterruptedException waitInterrupted) {
                    interrupted = true;
                }
            }
            if (lifecycleCleanupPending) {
                lifecycleCleanupPending = false;
                lifecycleCleanupRunning = true;
                lifecycleCleanupThread = Thread.currentThread();
                cleanup = true;
            }
        }
        if (cleanup) {
            completeLifecycleStop();
        } else {
            identity.shutdown();
        }
        restoreInterrupt(interrupted);
    }

    public void applyConfig(NetworkConfig next) {
        next.normalizeRuntimeBounds();
        ClientEndpointRoutes nextRoutes = new ClientEndpointRoutes(next.clientRoutes);
        NetworkConfig previous = config;
        config = next;
        clientEndpointRoutes = nextRoutes;
        dictionary.applyConfig(next);
        if (next.replication != null) {
            replicationManager.applyConfig(new ChunkReplicationManager.ReplicationConfig(next.replication.maxQueuedDiffsPerPeer));
            hashProbeScheduler.configure(next.replication.hashProbeIntervalSec, next.replication.hashProbeChunksPerTick);
        }
        boolean overrideChanged = !blank(previous.advertiseHostOverride).equals(blank(next.advertiseHostOverride));
        boolean restartNeeded = previous.enabled != next.enabled
            || previous.listenEnabled != next.listenEnabled
            || previous.listenPort != next.listenPort
            || overrideChanged
            || !blank(previous.gameHostOverride).equals(blank(next.gameHostOverride))
            || previous.gamePortOverride != next.gamePortOverride
            || !blank(previous.privateGameHostOverride).equals(blank(next.privateGameHostOverride))
            || previous.privateGamePortOverride != next.privateGamePortOverride
            || !blank(previous.serverName).equals(blank(next.serverName))
            || previous.transport.udsEnabled != next.transport.udsEnabled
            || !blank(previous.transport.udsDir).equals(blank(next.transport.udsDir));
        if (overrideChanged) {
            identity.forgetDetectedPublicHost();
        }
        if (restartNeeded) {
            stop();
            start();
            return;
        }
        rescheduleDictionaryRetrain(previous, next);
        for (Map.Entry<String, PeerConnection> entry : links.readyEntries()) {
            if (directory.find(entry.getKey()) == null) {
                entry.getValue().close("peer removed from config");
            }
        }
    }

    public boolean isRunning() {
        return running.get();
    }

    private LifecycleAdmission beginLifecycleAdmission() {
        synchronized (lifecycleGate) {
            if (!running.get() || lifecycleCleanupPending || lifecycleCleanupRunning) {
                return null;
            }
            lifecycleAdmissions++;
            lifecycleAdmissionDepth.set(lifecycleAdmissionDepth.get() + 1);
            return new LifecycleAdmission(lifecycleGeneration);
        }
    }

    private void endLifecycleAdmission() {
        boolean cleanup = false;
        synchronized (lifecycleGate) {
            int depth = lifecycleAdmissionDepth.get();
            if (depth <= 1) {
                lifecycleAdmissionDepth.remove();
            } else {
                lifecycleAdmissionDepth.set(depth - 1);
            }
            lifecycleAdmissions--;
            if (lifecycleAdmissions == 0) {
                if (lifecycleCleanupPending && !lifecycleCleanupRunning) {
                    lifecycleCleanupPending = false;
                    lifecycleCleanupRunning = true;
                    lifecycleCleanupThread = Thread.currentThread();
                    cleanup = true;
                }
                lifecycleGate.notifyAll();
            }
        }
        if (cleanup) {
            completeLifecycleStop();
        }
    }

    private boolean isLifecycleActive(LifecycleAdmission admission) {
        return running.get() && admission.generation() == lifecycleGeneration;
    }

    private void completeLifecycleStop() {
        try {
            identity.shutdown();
            hashProbeScheduler.stop();
            cancelDictionaryRetrain();
            ScheduledExecutorService executor = scheduler;
            scheduler = null;
            if (executor != null) {
                executor.shutdownNow();
            }
            ExecutorService pollExecutor = statusPollExecutor;
            statusPollExecutor = null;
            if (pollExecutor != null) {
                pollExecutor.shutdownNow();
            }
            listener.closeTransports();
            links.closeAll("shutdown");
            refreshConnectedPeers();
            presence.clear();
            nextStatusAttempt.clear();
            sideband.clear();
            pendingStatusRequests.clear();
            pendingStatusResponses.clear();
            statusResponseAckNonces.clear();
            statusRequestNonces.clear();
            statusResponseNonces.clear();
            statusPeerGates.clear();
            fragmenter.clear();
            statusPollInFlight.clear();
            dictionary.clearInboundTransfers();
            listener.clearBindings();
        } finally {
            synchronized (lifecycleGate) {
                lifecycleCleanupRunning = false;
                lifecycleCleanupThread = null;
                lifecycleGate.notifyAll();
            }
        }
    }

    private static void restoreInterrupt(boolean interrupted) {
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    public boolean isPeerReady(String name) {
        return isRawPeerReady(name) || isStatusPeerReady(name);
    }

    public boolean isSidebandOnlyPeer(String name) {
        return !isRawPeerReady(name) && isStatusPeerReady(name);
    }

    GameEndpoint gameEndpoint() {
        return identity.gameEndpoint();
    }

    GameEndpoint localPrivateGameEndpoint() {
        return identity.privateGameEndpoint();
    }

    public GameEndpoint playerEndpoint(String name, InetSocketAddress clientAddress) {
        GameEndpoint configured = clientEndpointRoutes.resolve(name, clientAddress);
        if (configured != null) {
            return configured;
        }
        NetworkConfig.PeerEntry peer = directory.find(name);
        return peer == null ? null : PeerEndpointResolver.playerTransferEndpoint(peer, clientAddress, privatePlayerEndpoint(name));
    }

    GameEndpoint reachableGameEndpoint(String name) {
        return presence.reachableGameEndpoint(name);
    }

    GameEndpoint privatePlayerEndpoint(String name) {
        NetworkConfig.PeerEntry peer = directory.find(name);
        if (peer == null) {
            return null;
        }
        PeerConnection connection = links.ready(name);
        InetSocketAddress rawPeerAddress = null;
        boolean loopbackTransport = false;
        if (connection != null && connection.getState() == PeerConnection.State.READY) {
            loopbackTransport = connection.channel().isLoopback();
            SocketAddress remoteAddress = connection.channel().remoteAddress();
            if (remoteAddress instanceof InetSocketAddress inetAddress) {
                rawPeerAddress = inetAddress;
            }
        }
        GameEndpoint statusGameEndpoint = !isRawPeerReady(name) && isStatusPeerReady(name)
            ? presence.reachableGameEndpoint(name)
            : null;
        return PeerEndpointResolver.privateGameEndpoint(
            peer,
            statusGameEndpoint,
            rawPeerAddress,
            loopbackTransport
        );
    }

    public CompletableFuture<EndpointValidation> validatePlayerEndpoint(String peerName, GameEndpoint endpoint) {
        ExecutorService executor = statusPollExecutor;
        if (endpoint == null || executor == null || !isRunning()) {
            return CompletableFuture.completedFuture(new EndpointValidation(EndpointValidation.State.FAILED,
                "destination game endpoint is unavailable"));
        }
        try {
            return CompletableFuture.supplyAsync(() -> validatePlayerEndpointNow(peerName, endpoint), executor)
                .completeOnTimeout(new EndpointValidation(EndpointValidation.State.FAILED, "game endpoint probe timed out"),
                    PLAYER_ENDPOINT_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException error) {
            return CompletableFuture.completedFuture(new EndpointValidation(EndpointValidation.State.FAILED,
                "network is stopping"));
        }
    }

    private EndpointValidation validatePlayerEndpointNow(String peerName, GameEndpoint endpoint) {
        try {
            if (!probeEndpoint(peerName, endpoint)) {
                return new EndpointValidation(EndpointValidation.State.FAILED,
                    endpoint.display() + " did not authenticate as " + peerName);
            }
            return new EndpointValidation(EndpointValidation.State.VERIFIED, endpoint.display());
        } catch (MinecraftStatusBridge.RequestUndeliveredException unreachable) {
            GameEndpoint privateEndpoint = privatePlayerEndpoint(peerName);
            if (privateEndpoint != null && !privateEndpoint.equals(endpoint)
                && !PeerEndpointResolver.isLocalAddress(GameEndpoint.literal(endpoint.host()))) {
                try {
                    if (probeEndpoint(peerName, privateEndpoint)) {
                        String detail = "destination verified at " + privateEndpoint.display()
                            + "; client route " + endpoint.display() + " cannot be reached from this server";
                        logger.info("net: " + peerName + " " + detail);
                        return new EndpointValidation(EndpointValidation.State.DESTINATION_VERIFIED, detail);
                    }
                } catch (IOException fallbackFailure) {
                    return new EndpointValidation(EndpointValidation.State.FAILED,
                        "game endpoints could not be verified: " + endpoint.display() + ", " + privateEndpoint.display());
                }
            }
            return new EndpointValidation(EndpointValidation.State.FAILED,
                "game endpoint is unreachable from this server: " + endpoint.display());
        } catch (IOException | RuntimeException failure) {
            return new EndpointValidation(EndpointValidation.State.FAILED,
                "game endpoint probe failed for " + endpoint.display() + ": " + failure.getMessage());
        }
    }

    private boolean probeEndpoint(String peerName, GameEndpoint endpoint) throws IOException {
        MinecraftStatusBridge.StatusPacket request = MinecraftStatusBridge.createEndpointProbe(identity.snapshot(), peerName, 0L);
        MinecraftStatusBridge.StatusPacket response = statusBridge.pollEndpoint(endpoint, request);
        return response != null && response.ackNonce() == request.nonce()
            && authenticatedEndpointProbe(response, peerName);
    }

    private boolean authenticatedEndpointProbe(MinecraftStatusBridge.StatusPacket packet, String expectedPeer) {
        byte[] expectedKey = trust.key(expectedPeer);
        return isRunning() && config.enabled && packet.endpointProbe() && packet.messages().isEmpty()
            && expectedKey != null && expectedPeer.equals(packet.sourceServer())
            && getLocalName().equals(packet.targetServer()) && statusBridgeIncompatibility(packet) == null
            && Ed25519.sameKey(expectedKey, packet.publicKey()) && packet.verify();
    }

    boolean isRawPeerReady(String name) {
        return links.isRawReady(name);
    }

    boolean isStatusPeerReady(String name) {
        return presence.isReady(name);
    }

    public void sendToPeers(Collection<String> peerNames, WireMessage message) {
        if (message instanceof WireMessage.Routed) {
            return;
        }
        if (WireMessage.Routed.isRelayAnnouncement(message.type())) {
            for (String name : peerNames) {
                send(name, message);
            }
            return;
        }
        OutboundFrame frame = new OutboundFrame(message);
        for (String name : peerNames) {
            if (!peerAccepts(name, message.type())) {
                continue;
            }
            PeerConnection connection = links.ready(name);
            if (connection != null && connection.getState() == PeerConnection.State.READY) {
                connection.send(frame);
            } else {
                send(name, message);
            }
        }
    }

    /**
     * Whether bulk data already queued for this peer should drain before more is produced. The raw queue is
     * bounded by frame count and the sideband by bytes, so a sender that keeps producing fills either with
     * payloads the peer has not read yet.
     */
    public boolean dataBacklogged(String peerName) {
        PeerConnection connection = links.ready(peerName);
        if (connection != null) {
            return connection.getDataQueueSize() >= RAW_DATA_BACKLOG_FRAMES;
        }
        return sideband.queuedBytes(peerName) >= SIDEBAND_BACKLOG_BYTES;
    }

    public boolean send(String peerName, WireMessage message) {
        if (message instanceof WireMessage.Routed || !peerAccepts(peerName, message.type())) {
            return false;
        }
        PeerConnection connection = links.ready(peerName);
        if (connection != null) {
            if (WireMessage.Routed.isRelayAnnouncement(message.type())) {
                return relay.sendRouted(connection, peerName, RelayRouter.ROUTE_TTL, message);
            }
            return connection.send(message);
        }
        NetworkConfig.PeerEntry peer = directory.find(peerName);
        boolean sidebandCapable = canQueueStatusBridge(peer);
        String nextHop = relay.nextHop(peerName);
        boolean relayHop = nextHop != null && !nextHop.equals(peerName) && !nextHop.equals(getLocalName());
        if (sidebandCapable && (isStatusPeerReady(peerName) || !relayHop)) {
            return enqueueSideband(peerName, message);
        }
        if (relayHop) {
            PeerConnection route = links.ready(nextHop);
            if (route != null) {
                return relay.sendRouted(route, peerName, RelayRouter.ROUTE_TTL, message);
            }
            NetworkConfig.PeerEntry routedPeer = directory.find(nextHop);
            if (routedPeer != null && canQueueStatusBridge(routedPeer)
                && relay.enqueueRouted(nextHop, peerName, RelayRouter.ROUTE_TTL, message)) {
                return true;
            }
        }
        return sidebandCapable && enqueueSideband(peerName, message);
    }

    /**
     * Whether a guarded type may go to this peer. An unknown capability set (no link and no status
     * packet yet) is not a refusal: that is the bootstrap case, and the frame still has to find a
     * transport. A known set that lacks the bit is, so a peer never receives an id it cannot decode.
     */
    private boolean peerAccepts(String peerName, WireMessageType type) {
        WireCapability guard = WireGuard.of(type);
        if (guard == null) {
            return true;
        }
        long capabilities = peerCapabilities(peerName);
        return capabilities == 0L || guard.in(capabilities);
    }

    /** Queues a frame on the game-port status sideband; an unverified direct route only wins over a live relay hop once the sideband is ready. */
    private boolean enqueueSideband(String peerName, WireMessage message) {
        if (WireMessage.Routed.isRelayAnnouncement(message.type())) {
            return relay.enqueueRouted(peerName, peerName, RelayRouter.ROUTE_TTL, message);
        }
        OutboundFrame frame = new OutboundFrame(message);
        dictionary.recordFrameSample(frame);
        if (!sideband.enqueue(peerName, frame)) {
            return false;
        }
        if (SidebandQueue.isLatencyCritical(message)) {
            nudgeStatusPoll(peerName);
        }
        return true;
    }

    public NetworkConfig.PeerEntry getPeer(String name) {
        return directory.find(name);
    }

    public List<PeerStatus> status() {
        return reporter.status();
    }

    public List<PeerSnapshot> peerSnapshots() {
        return reporter.peerSnapshots();
    }

    public int connectedPeers() {
        return connectedPeers;
    }

    public int knownPeerCount() {
        return directory.all().size();
    }

    private void refreshConnectedPeers() {
        connectedPeers = links.readyCount();
    }

    public WireCompression wireCompressionMetrics() {
        return dictionary.compression();
    }

    public DictionarySampleCollector dictionarySampleCollector() {
        return dictionary.sampleCollector();
    }

    public DebugSnapshot debugSnapshot() {
        return reporter.debugSnapshot();
    }

    public List<String> diagnostics() {
        return reporter.diagnostics();
    }

    public MinecraftStatusBridge.StatusPacket handleStatusBridgeRequest(MinecraftStatusBridge.StatusPacket request) {
        LifecycleAdmission admission = beginLifecycleAdmission();
        if (admission == null) {
            return null;
        }
        try {
            String sourceServer = request.sourceServer();
            if (request.endpointProbe()) {
                return authenticatedEndpointProbe(request, sourceServer) && request.ackNonce() == 0L
                    ? MinecraftStatusBridge.createEndpointProbe(identity.snapshot(), sourceServer, request.nonce()) : null;
            }
            if (isRawPeerReady(sourceServer) || !acceptStatusBridgePacket(request, null, admission)) {
                return null;
            }
            synchronized (statusPeerGate(sourceServer)) {
                if (isRawPeerReady(sourceServer)) {
                    return null;
                }
                if (!markStatusBridgeReady(sourceServer, -1L, admission)) {
                    return null;
                }
                long now = System.currentTimeMillis();
                PendingStatusResponse pendingResponse = pendingStatusResponses.get(sourceServer);
                if (pendingResponse != null && request.ackNonce() == pendingResponse.packet().nonce()) {
                    if (pendingStatusResponses.remove(sourceServer, pendingResponse)) {
                        pendingResponse.batch().commit();
                    }
                    pendingResponse = null;
                } else if (pendingResponse != null && pendingResponse.createdAtMillis() + STATUS_RESPONSE_ACK_TTL_MS < now) {
                    if (pendingStatusResponses.remove(sourceServer, pendingResponse)) {
                        pendingResponse.batch().requeue();
                    }
                    pendingResponse = null;
                }
                if (pendingResponse != null) {
                    return pendingResponse.packet();
                }

                NonceWindow requestNonces = statusRequestNonces.computeIfAbsent(sourceServer,
                    ignored -> new NonceWindow(STATUS_NONCE_WINDOW_CAPACITY));
                if (!requestNonces.contains(request.nonce())) {
                    if (!receiveStatusBridgeMessages(sourceServer, request.messages(), admission)) {
                        return null;
                    }
                    requestNonces.add(request.nonce());
                }

                SidebandOutbox.DrainBatch batch = sideband.drain(sourceServer, STATUS_BRIDGE_FRAME_BUDGET_BYTES);
                try {
                    if (!isLifecycleActive(admission)) {
                        batch.requeue();
                        return null;
                    }
                    MinecraftStatusBridge.StatusPacket response = createStatusBridgePacket(sourceServer, batch.messages(), request.nonce());
                    if (batch.messages().isEmpty()) {
                        batch.commit();
                    } else {
                        pendingStatusResponses.put(sourceServer, new PendingStatusResponse(response, batch, now));
                    }
                    return response;
                } catch (RuntimeException e) {
                    batch.requeue();
                    throw e;
                }
            }
        } finally {
            endLifecycleAdmission();
        }
    }

    void logStatusBridgeFailure(String message, Throwable throwable) {
        logger.log(Level.WARNING, "net: " + message, throwable);
    }

    boolean handleStatusBridgeResponse(String expectedPeerName, MinecraftStatusBridge.StatusPacket response, long rttMillis) {
        return handleStatusBridgeResponse(expectedPeerName, response, rttMillis, null);
    }

    boolean handleStatusBridgeResponse(String expectedPeerName,
                                       MinecraftStatusBridge.StatusPacket response,
                                       long rttMillis, GameEndpoint reachableGameEndpoint) {
        if (response == null) {
            return false;
        }
        LifecycleAdmission admission = beginLifecycleAdmission();
        if (admission == null) {
            return false;
        }
        try {
            if (isRawPeerReady(expectedPeerName) || !acceptStatusBridgePacket(response, expectedPeerName, admission)) {
                return false;
            }
            String sourceServer = response.sourceServer();
            if (reachableGameEndpoint != null) {
                presence.rememberReachableGameEndpoint(sourceServer, reachableGameEndpoint);
            }
            synchronized (statusPeerGate(sourceServer)) {
                if (isRawPeerReady(sourceServer)) {
                    return false;
                }
                if (!markStatusBridgeReady(sourceServer, rttMillis, admission)) {
                    return false;
                }
                NonceWindow responseNonces = statusResponseNonces.computeIfAbsent(sourceServer,
                    ignored -> new NonceWindow(STATUS_NONCE_WINDOW_CAPACITY));
                if (!responseNonces.contains(response.nonce())) {
                    if (!receiveStatusBridgeMessages(sourceServer, response.messages(), admission)) {
                        return false;
                    }
                    responseNonces.add(response.nonce());
                }
                if (!isLifecycleActive(admission)) {
                    return false;
                }
                statusResponseAckNonces.put(sourceServer, response.nonce());
                return true;
            }
        } finally {
            endLifecycleAdmission();
        }
    }

    MinecraftStatusBridge.StatusPacket createStatusBridgePacket(String targetServer, List<MinecraftStatusBridge.EncodedMessage> messages) {
        return createStatusBridgePacket(targetServer, messages, statusResponseAckNonces.getOrDefault(targetServer, 0L));
    }

    private MinecraftStatusBridge.StatusPacket createStatusBridgePacket(String targetServer,
                                                                         List<MinecraftStatusBridge.EncodedMessage> messages,
                                                                         long ackNonce) {
        LocalIdentity local = identity.snapshot();
        return MinecraftStatusBridge.create(local.serverName(), targetServer, WireCodec.PROTOCOL_VERSION,
            local.mcVersion(), local.pluginVersion(), local.gameEndpoint().host(), local.gameEndpoint().port(),
            local.privateGameEndpoint(), local.advertiseHost(), local.wormholePort(), local.publicKey(), local.privateKey(),
            local.capabilities(), ackNonce, messages);
    }

    @Override
    public boolean approvePeer(PeerConnection connection, String peerName, String peerMcVersion, String peerPluginVersion, byte[] publicKey) {
        if (peerName == null || peerName.isBlank() || peerName.equals(getLocalName())) {
            return false;
        }
        PluginVersionPolicy.Verdict verdict = PluginVersionPolicy.check(config.pluginVersionPolicy, identity.pluginVersion(), peerPluginVersion,
            localCapabilities(), connection.negotiatedCapabilities());
        if (!verdict.accepted()) {
            logger.warning("net: rejected link from " + peerName + " (" + connection.describeRemote() + "): " + verdict.rejection());
            return false;
        }
        return trust.approveConnection(peerName, publicKey);
    }

    private boolean acceptStatusBridgePacket(MinecraftStatusBridge.StatusPacket packet, String expectedSource,
                                             LifecycleAdmission admission) {
        if (!isLifecycleActive(admission) || !config.enabled || packet.endpointProbe()) {
            return false;
        }
        String sourceServer = packet.sourceServer();
        if (sourceServer == null || sourceServer.isBlank() || sourceServer.equals(getLocalName())) {
            return false;
        }
        if (expectedSource != null && !expectedSource.equals(sourceServer)) {
            return false;
        }
        String targetServer = packet.targetServer();
        if (targetServer != null && !targetServer.isBlank() && !targetServer.equals(getLocalName())) {
            return false;
        }
        if (!packet.verify()) {
            logger.warning("net: rejecting status sideband from " + sourceServer + " because authentication failed");
            return false;
        }
        String incompatibility = statusBridgeIncompatibility(packet);
        if (incompatibility != null) {
            dialer.setLastError(sourceServer, "game-port status sideband rejected: " + incompatibility);
            if (statusPollFailing.add(sourceServer)) {
                logger.warning("net: rejecting status sideband from " + sourceServer + " because " + incompatibility);
            }
            return false;
        }
        if (!trust.approveSideband(sourceServer, packet.publicKey())) {
            return false;
        }
        statusPeerCapabilities.put(sourceServer, packet.capabilities());
        reportReducedCapability(sourceServer, packet.capabilities() & localCapabilities());
        directory.learnFromStatusPacket(packet);
        return true;
    }

    /**
     * Capability bits negotiated with a peer: the raw-link intersection when a ready link exists, otherwise
     * the intersection with the last authenticated status-sideband packet, otherwise 0.
     */
    public long peerCapabilities(String name) {
        PeerConnection connection = name == null ? null : links.ready(name);
        if (connection != null && connection.getState() == PeerConnection.State.READY) {
            return connection.negotiatedCapabilities();
        }
        Long advertised = name == null ? null : statusPeerCapabilities.get(name);
        return advertised == null ? 0L : advertised.longValue() & localCapabilities();
    }

    /** Measured round trip to a peer over its live link (raw or sideband), or -1 when unknown. */
    public long peerRttMillis(String name) {
        PeerConnection connection = name == null ? null : links.ready(name);
        if (connection != null && connection.getState() == PeerConnection.State.READY) {
            return connection.getRttMillis();
        }
        return presence.rttOrDefault(name, -1L);
    }

    /** The capability set this server advertises, reduced by the lanes its configuration turns off. */
    public long localCapabilities() {
        return WireCapability.localSet(config);
    }

    public boolean peerSupports(String name, WireCapability capability) {
        return capability != null && capability.in(peerCapabilities(name));
    }

    private String statusBridgeIncompatibility(MinecraftStatusBridge.StatusPacket packet) {
        if (!WireCodec.isCompatibleProtocol(packet.protocolVersion())) {
            return "wire protocol mismatch: peer " + packet.protocolVersion() + ", local " + WireCodec.PROTOCOL_VERSION
                + " (accepts " + WireCodec.MIN_COMPATIBLE_PROTOCOL + "-" + WireCodec.PROTOCOL_VERSION + ")";
        }
        if (!identity.mcVersion().equals(packet.mcVersion())) {
            return "Minecraft version mismatch: peer " + packet.mcVersion() + ", local " + identity.mcVersion();
        }
        PluginVersionPolicy.Verdict verdict = PluginVersionPolicy.check(config.pluginVersionPolicy, identity.pluginVersion(), packet.pluginVersion(),
            localCapabilities(), packet.capabilities() & localCapabilities());
        return verdict.accepted() ? null : verdict.rejection();
    }

    private void reportReducedCapability(String name, long negotiatedCapabilities) {
        long missing = localCapabilities() & ~negotiatedCapabilities;
        if (missing == 0L) {
            reducedCapabilityLogged.remove(name);
            return;
        }
        if (reducedCapabilityLogged.add(name)) {
            logger.info("net: peer " + name + " links with reduced capability: " + PluginVersionPolicy.describe(missing));
        }
    }

    @Override
    public boolean reserveLink(PeerConnection connection, String peerName) {
        return links.reserve(getLocalName(), peerName, connection);
    }

    @Override
    public void onReady(PeerConnection connection) {
        links.removePending(connection);
        LifecycleAdmission admission = beginLifecycleAdmission();
        if (admission == null) {
            connection.close("network stopped during handshake completion");
            return;
        }
        try {
            if (!isLifecycleActive(admission) || connection.getState() != PeerConnection.State.READY) {
                connection.close("network stopped during handshake completion");
                return;
            }
            String name = connection.getPeerName();
            boolean sidebandWasReady = isStatusPeerReady(name);
            dialer.resetDialState(name);
            directory.learnFromConnection(connection);
            if (!isLifecycleActive(admission)) {
                connection.close("network stopped during handshake completion");
                return;
            }

            if (!links.promote(name, connection, this::initiatorName)) {
                refreshConnectedPeers();
                return;
            }
            if (!isLifecycleActive(admission) || connection.getState() != PeerConnection.State.READY) {
                links.removeReady(name, connection);
                connection.close("network stopped during handshake completion");
                refreshConnectedPeers();
                return;
            }

            refreshConnectedPeers();

            synchronized (statusPeerGate(name)) {
                clearStatusSidebandLocked(name);
            }
            if (!isLifecycleActive(admission)) {
                links.removeReady(name, connection);
                connection.close("network stopped during handshake completion");
                refreshConnectedPeers();
                return;
            }

            logger.info("net: peer " + name + " connected (" + (connection.isDialer() ? "dialed" : "accepted") + " " + connection.describeRemote()
                + ", protocol " + connection.negotiatedProtocolVersion() + ")");
            reportReducedCapability(name, connection.negotiatedCapabilities());
            BiConsumer<String, Boolean> sink = peerStateSink;
            if (sidebandWasReady && sink != null) {
                sink.accept(name, false);
                if (!isLifecycleActive(admission)) {
                    return;
                }
            }
            dictionary.onPeerReady(connection);
            if (!isLifecycleActive(admission)) {
                return;
            }
            relay.sendRelayedDirectoriesTo(name);
            announcer.onPeerReady(name);
            if (sink != null && isLifecycleActive(admission)) {
                sink.accept(name, true);
            }
        } finally {
            endLifecycleAdmission();
        }
    }

    private String initiatorName(PeerConnection connection) {
        return connection.isDialer() ? getLocalName() : connection.getPeerName();
    }

    @Override
    public void onMessage(PeerConnection connection, WireMessage message) {
        if (dictionary.handleMessage(connection, message)) {
            return;
        }
        if (message instanceof WireMessage.Routed routed) {
            relay.handleRouted(connection.getPeerName(), routed);
            return;
        }
        deliverMessage(connection.getPeerName(), message);
    }

    void maybeRetrainDictionary() {
        dictionary.purgeExpired(System.currentTimeMillis());
        dictionary.maybeRetrain();
    }

    long scheduledDictionaryRetrainSec() {
        return scheduledDictionaryRetrainSec;
    }

    private void rescheduleDictionaryRetrain(NetworkConfig previous, NetworkConfig next) {
        if (!running.get()) {
            return;
        }
        long nextSec = retrainIntervalSec(next);
        if (retrainIntervalSec(previous) == nextSec) {
            return;
        }
        ScheduledExecutorService executor = scheduler;
        if (executor == null) {
            return;
        }
        scheduleDictionaryRetrain(executor, nextSec);
    }

    private void scheduleDictionaryRetrain(ScheduledExecutorService executor, long retrainSec) {
        cancelDictionaryRetrain();
        dictionaryRetrainTask = executor.scheduleWithFixedDelay(this::maybeRetrainDictionary, retrainSec, retrainSec, TimeUnit.SECONDS);
        scheduledDictionaryRetrainSec = retrainSec;
    }

    private void cancelDictionaryRetrain() {
        ScheduledFuture<?> task = dictionaryRetrainTask;
        dictionaryRetrainTask = null;
        if (task != null) {
            task.cancel(false);
        }
    }

    private static long retrainIntervalSec(NetworkConfig networkConfig) {
        if (networkConfig == null || networkConfig.transport == null) {
            return 30L;
        }
        return Math.max(30L, networkConfig.transport.compressionRetrainIntervalSec);
    }

    void retrainNow() {
        dictionary.retrainNow();
    }

    private boolean receiveStatusBridgeMessages(String peerName, List<WireMessage> messages,
                                                LifecycleAdmission admission) {
        for (WireMessage message : messages) {
            if (!isLifecycleActive(admission) || !receiveStatusBridgeMessage(peerName, message)
                || !isLifecycleActive(admission)) {
                return false;
            }
        }
        return true;
    }

    private boolean receiveStatusBridgeMessage(String peerName, WireMessage message) {
        SidebandFragmenter.Reassembled reassembledMessage = null;
        if (message instanceof WireMessage.SidebandFragment fragment) {
            SidebandFragmenter.Result fragmentResult = fragmenter.receive(peerName, fragment);
            if (!fragmentResult.accepted()) {
                return false;
            }
            reassembledMessage = fragmentResult.completed();
            if (reassembledMessage == null) {
                return true;
            }
            message = reassembledMessage.message();
        }
        boolean accepted;
        if (message instanceof WireMessage.Routed routed) {
            accepted = relay.handleRouted(peerName, routed) != RelayRouter.Outcome.UNROUTED;
        } else {
            deliverMessage(peerName, message);
            accepted = true;
        }
        if (accepted && reassembledMessage != null) {
            fragmenter.discard(reassembledMessage);
        }
        return accepted;
    }

    private boolean markStatusBridgeReady(String peerName, long rttMillis, LifecycleAdmission admission) {
        if (!isLifecycleActive(admission)) {
            return false;
        }
        boolean wasReady = isPeerReady(peerName);
        long now = System.currentTimeMillis();
        presence.mark(peerName, now, rttMillis);
        dialer.clearFailures(peerName);
        if (!wasReady) {
            logger.info("net: peer " + peerName + " connected (game-port status sideband)");
            relay.sendRelayedDirectoriesTo(peerName);
            if (!isLifecycleActive(admission)) {
                return false;
            }
            BiConsumer<String, Boolean> sink = peerStateSink;
            if (sink != null) {
                sink.accept(peerName, true);
            }
        }
        return isLifecycleActive(admission);
    }

    void deliverMessage(String peerName, WireMessage message) {
        if (mesh.handle(peerName, message)) {
            return;
        }
        if (WireMessageHandlers.dispatch(peerName, message)) {
            return;
        }
        BiConsumer<String, WireMessage> sink = messageSink;
        if (sink != null) {
            sink.accept(peerName, message);
        }
    }

    @Override
    public void onClosed(PeerConnection connection, String reason) {
        dictionary.onPeerClosed(connection);
        links.removePending(connection);
        String name = connection.getPeerName();
        boolean wasReady = name != null && links.removeReady(name, connection);
        if (name != null) {
            links.release(name, connection);
        }
        refreshConnectedPeers();
        if (wasReady) {
            logger.info("net: peer " + name + " disconnected: " + reason);
            relay.forgetVia(name);
            if (!isStatusPeerReady(name)) {
                BiConsumer<String, Boolean> sink = peerStateSink;
                if (sink != null) {
                    sink.accept(name, false);
                }
            }
        }
        if (name != null && connection.isDialer() && !links.isRawReady(name)) {
            dialer.registerFailure(name);
            if (!wasReady && reason != null && !reason.startsWith("duplicate connection") && !"shutdown".equals(reason)) {
                dialer.setLastError(name, connection.describeRemote() + " - " + reason);
            }
        }
    }

    boolean acceptInbound(PeerTransport.PeerChannel channel) {
        if (!running.get()) {
            closeRejectedChannel(channel);
            return false;
        }
        PeerConnection connection = new PeerConnection(channel, false, identity.snapshot(), null, null, this, this, inboundLanes);
        if (!links.tryAddInboundPending(connection)) {
            closeRejectedChannel(channel);
            return false;
        }
        if (!running.get()) {
            connection.close("network stopped during connection admission");
            return false;
        }
        connection.start();
        return true;
    }

    void startDialedConnection(PeerTransport.PeerChannel channel, String peerName) {
        if (!running.get()) {
            closeRejectedChannel(channel);
            return;
        }
        PeerConnection connection = new PeerConnection(channel, true, identity.snapshot(), peerName, trust.key(peerName), this, this, inboundLanes);
        links.addPending(connection);
        if (!running.get()) {
            connection.close("network stopped during connection admission");
            return;
        }
        connection.start();
    }

    private void closeRejectedChannel(PeerTransport.PeerChannel channel) {
        try {
            channel.close();
        } catch (IOException e) {
            logger.log(Level.FINE, "net: failed to close rejected connection from " + channel.describeRemote(), e);
        }
    }

    private void pollStatusBridges() {
        ExecutorService exec = statusPollExecutor;
        if (exec == null) {
            return;
        }
        long now = System.currentTimeMillis();
        String localName = getLocalName();
        for (NetworkConfig.PeerEntry peer : directory.all()) {
            if (peer.name == null || peer.name.isBlank() || peer.name.equals(localName) || !PeerDirectory.isDialable(peer)) {
                continue;
            }
            if (isRawPeerReady(peer.name) || !PeerDirectory.canUseStatusBridge(peer)) {
                continue;
            }
            if (now < nextStatusAttempt.getOrDefault(peer.name, 0L)) {
                continue;
            }
            if (statusPollInFlight.contains(peer.name)) {
                continue;
            }
            try {
                exec.execute(() -> pollStatusBridge(peer, System.currentTimeMillis(), false));
            } catch (RejectedExecutionException ignored) {
            }
        }
    }

    void nudgeStatusPoll(String peerName) {
        ExecutorService exec = statusPollExecutor;
        if (exec == null) {
            return;
        }
        NetworkConfig.PeerEntry peer = directory.find(peerName);
        if (peer == null || peer.name.equals(getLocalName()) || isRawPeerReady(peerName) || !PeerDirectory.canUseStatusBridge(peer)) {
            return;
        }
        nextStatusAttempt.put(peerName, 0L);
        try {
            exec.execute(() -> pollStatusBridge(peer, System.currentTimeMillis(), true));
        } catch (RejectedExecutionException ignored) {
        }
    }

    private void pollStatusBridge(NetworkConfig.PeerEntry peer, long now, boolean ignoreSchedule) {
        if (isRawPeerReady(peer.name) || !PeerDirectory.canUseStatusBridge(peer)) {
            return;
        }
        if (!ignoreSchedule && now < nextStatusAttempt.getOrDefault(peer.name, 0L)) {
            return;
        }
        if (!statusPollInFlight.add(peer.name)) {
            return;
        }
        try {
            for (int continuation = 0; continuation < STATUS_BRIDGE_MAX_CONTINUATIONS; continuation++) {
                if (isRawPeerReady(peer.name)) {
                    return;
                }
                if (!pollStatusBridgeOnce(peer)) {
                    return;
                }
            }
        } finally {
            statusPollInFlight.remove(peer.name);
        }
    }

    boolean pollStatusBridgeOnce(NetworkConfig.PeerEntry peer) {
        if (isRawPeerReady(peer.name)) {
            return false;
        }
        long started = System.currentTimeMillis();
        nextStatusAttempt.put(peer.name, started + STATUS_BRIDGE_FAST_INTERVAL_MS);
        PendingStatusRequest pendingRequest;
        synchronized (statusPeerGate(peer.name)) {
            if (isRawPeerReady(peer.name)) {
                return false;
            }
            pendingRequest = pendingStatusRequests.get(peer.name);
            if (pendingRequest == null) {
                SidebandOutbox.DrainBatch batch = sideband.drain(peer.name, statusRequestBudgetFor(peer.name));
                try {
                    List<MinecraftStatusBridge.EncodedMessage> drained = batch.messages();
                    MinecraftStatusBridge.StatusPacket packet = createStatusBridgePacket(peer.name, drained);
                    pendingRequest = new PendingStatusRequest(packet, batch, drained, System.currentTimeMillis());
                    pendingStatusRequests.put(peer.name, pendingRequest);
                } catch (RuntimeException e) {
                    batch.requeue();
                    throw e;
                }
            }
        }
        List<MinecraftStatusBridge.EncodedMessage> messages = pendingRequest.messages();
        try {
            MinecraftStatusBridge.PollResult poll = statusBridge.pollWithEndpoint(peer, pendingRequest.packet());
            MinecraftStatusBridge.StatusPacket response = poll.packet();
            if (!handleStatusBridgeResponse(
                peer.name,
                response,
                System.currentTimeMillis() - started,
                poll.endpoint()
            )) {
                throw new IOException("status sideband response was rejected");
            }
            if (isRawPeerReady(peer.name)) {
                return false;
            }
            boolean requestAcknowledged = response.ackNonce() == pendingRequest.packet().nonce();
            synchronized (statusPeerGate(peer.name)) {
                if (isRawPeerReady(peer.name)) {
                    return false;
                }
                PendingStatusRequest current = pendingStatusRequests.get(peer.name);
                if (current == pendingRequest) {
                    if (requestAcknowledged) {
                        pendingStatusRequests.remove(peer.name, pendingRequest);
                        pendingRequest.batch().commit();
                    } else {
                        MinecraftStatusBridge.StatusPacket rotated = createStatusBridgePacket(peer.name, messages);
                        pendingStatusRequests.put(peer.name,
                            new PendingStatusRequest(rotated, pendingRequest.batch(), messages, System.currentTimeMillis()));
                    }
                }
            }
            recordStatusRequestSuccess(peer.name);
            dialer.clearLastError(peer.name);
            if (statusPollFailing.remove(peer.name)) {
                logger.info("net: status sideband to " + peer.name + " recovered");
            }
            boolean dataFlowing = !messages.isEmpty()
                || (response != null && !response.messages().isEmpty())
                || sideband.pending(peer.name)
                || !requestAcknowledged;
            if (!dataFlowing) {
                nextStatusAttempt.put(peer.name, System.currentTimeMillis() + STATUS_BRIDGE_INTERVAL_MS);
                return false;
            }
            return sideband.pending(peer.name)
                || !response.messages().isEmpty()
                || !requestAcknowledged;
        } catch (IOException | RuntimeException e) {
            boolean undelivered = e instanceof MinecraftStatusBridge.RequestUndeliveredException;
            long failedAtMillis = System.currentTimeMillis();
            synchronized (statusPeerGate(peer.name)) {
                if ((undelivered || failedAtMillis - pendingRequest.createdAtMillis() >= STATUS_REQUEST_RETRY_TTL_MS)
                    && pendingStatusRequests.remove(peer.name, pendingRequest)) {
                    pendingRequest.batch().requeue();
                }
            }
            if (isRawPeerReady(peer.name)) {
                return false;
            }
            recordStatusRequestFailure(peer.name);
            nextStatusAttempt.put(peer.name, System.currentTimeMillis() + STATUS_BRIDGE_FAIL_BACKOFF_MS);
            String failure = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            if (!isRawPeerReady(peer.name)) {
                dialer.setLastError(peer.name, PeerDirectory.statusBridgeAddress(peer) + " - " + failure);
            }
            if (!messages.isEmpty() && statusPollFailing.add(peer.name)) {
                logger.warning("net: status sideband data poll to " + peer.name + " failed (" + failure + "); request carried "
                    + messages.size() + " message(s) ~" + drainedFrameBytes(messages) + " frame bytes. Check the destination game endpoint and /wh network status on each server for its actual raw listener port.");
            }
            return false;
        }
    }

    int statusRequestBudgetFor(String peerName) {
        return sideband.budgetFor(peerName);
    }

    void recordStatusRequestSuccess(String peerName) {
        sideband.recordSuccess(peerName);
    }

    void recordStatusRequestFailure(String peerName) {
        sideband.recordFailure(peerName);
    }

    private static int drainedFrameBytes(List<MinecraftStatusBridge.EncodedMessage> messages) {
        int total = 0;
        for (int i = 0; i < messages.size(); i++) {
            total += messages.get(i).frame().length;
        }
        return total;
    }

    private void keepalive() {
        long now = System.currentTimeMillis();
        expireStatusBridgePeers(now);
        fragmenter.expire(now);
        expirePendingStatusDeliveries(now);
        OutboundFrame ping = new OutboundFrame(new WireMessage.Ping(now));
        for (PeerConnection connection : links.readyConnections()) {
            connection.send(ping);
        }
    }

    List<MinecraftStatusBridge.EncodedMessage> drainStatusOutbox(String peerName, int budgetBytes) {
        SidebandOutbox.DrainBatch batch = sideband.drain(peerName, budgetBytes);
        List<MinecraftStatusBridge.EncodedMessage> messages = batch.messages();
        batch.commit();
        return messages;
    }

    long statusOutboxQueuedBytes(String peerName) {
        return sideband.queuedBytes(peerName);
    }

    long statusOutboxQueuedCount(String peerName) {
        return sideband.queuedCount(peerName);
    }

    long statusOutboxDroppedBytes(String peerName) {
        return sideband.droppedBytes(peerName);
    }

    long statusOutboxDroppedCount(String peerName) {
        return sideband.droppedCount(peerName);
    }

    boolean hasPendingStatusResponse(String peerName) {
        return pendingStatusResponses.containsKey(peerName);
    }

    void expirePendingStatusDeliveries(long nowMillis) {
        for (String peerName : new HashSet<>(pendingStatusResponses.keySet())) {
            synchronized (statusPeerGate(peerName)) {
                PendingStatusResponse pendingResponse = pendingStatusResponses.get(peerName);
                if (pendingResponse != null && pendingResponse.createdAtMillis() + STATUS_RESPONSE_ACK_TTL_MS < nowMillis
                    && pendingStatusResponses.remove(peerName, pendingResponse)) {
                    pendingResponse.batch().requeue();
                }
            }
        }
    }

    private Object statusPeerGate(String peerName) {
        return statusPeerGates.computeIfAbsent(peerName, ignored -> new Object());
    }

    private void clearStatusSidebandLocked(String peerName) {
        pendingStatusRequests.remove(peerName);
        pendingStatusResponses.remove(peerName);
        sideband.forget(peerName);
        statusResponseAckNonces.remove(peerName);
        statusRequestNonces.remove(peerName);
        statusResponseNonces.remove(peerName);
        presence.forget(peerName);
        nextStatusAttempt.remove(peerName);
        statusPollFailing.remove(peerName);
        fragmenter.forget(peerName);
    }

    private void expireStatusBridgePeers(long now) {
        for (String peerName : presence.expire(now)) {
            if (!isRawPeerReady(peerName)) {
                logger.info("net: peer " + peerName + " disconnected: game-port status sideband timed out");
                BiConsumer<String, Boolean> sink = peerStateSink;
                if (sink != null) {
                    sink.accept(peerName, false);
                }
            }
        }
    }

    boolean canQueueStatusBridge(NetworkConfig.PeerEntry peer) {
        return peer != null && !isRawPeerReady(peer.name)
            && (PeerDirectory.canUseStatusBridge(peer) || isStatusPeerReady(peer.name));
    }

    private static String blank(String value) {
        return value == null ? "" : value;
    }

    private record LifecycleAdmission(long generation) {
    }

    record PendingStatusRequest(MinecraftStatusBridge.StatusPacket packet,
                                SidebandOutbox.DrainBatch batch,
                                List<MinecraftStatusBridge.EncodedMessage> messages,
                                long createdAtMillis) {
    }

    private record PendingStatusResponse(MinecraftStatusBridge.StatusPacket packet,
                                         SidebandOutbox.DrainBatch batch,
                                         long createdAtMillis) {
    }

    static final class NonceWindow {
        private final int capacity;
        private final ArrayDeque<Long> order = new ArrayDeque<>();
        private final Set<Long> seen = new HashSet<>();

        NonceWindow(int capacity) {
            if (capacity <= 0) {
                throw new IllegalArgumentException("capacity must be positive");
            }
            this.capacity = capacity;
        }

        synchronized boolean contains(long nonce) {
            return seen.contains(nonce);
        }

        synchronized boolean add(long nonce) {
            if (!seen.add(nonce)) {
                return false;
            }
            order.addLast(nonce);
            while (order.size() > capacity) {
                seen.remove(order.removeFirst());
            }
            return true;
        }

        synchronized int size() {
            return seen.size();
        }
    }
    public record Options(NetworkConfig config, String mcVersion, String pluginVersion, int gamePort,
                          Path dataDirectory, JsonDocuments documents, int gameProtocolVersion) {
    }
}
