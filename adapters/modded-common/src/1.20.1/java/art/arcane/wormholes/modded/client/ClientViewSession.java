package art.arcane.wormholes.modded.client;

import art.arcane.wormholes.render.client.session.SeamlessCrossCheck;
import art.arcane.wormholes.network.client.PortalGrabExtension;
import art.arcane.wormholes.modded.clientview.LocalPlateHandles;
import art.arcane.optics.entity.EntitySnapshot;
import art.arcane.optics.stream.ViewStreamCapability;
import art.arcane.optics.stream.EnvironmentState;
import art.arcane.optics.stream.ViewStreamHandshake;
import art.arcane.optics.stream.ViewStreamMessage;
import art.arcane.optics.stream.ViewStreamLimits;
import art.arcane.optics.stream.ViewStreamProtocolException;
import art.arcane.optics.stream.PlateHandoff;
import art.arcane.optics.aperture.ApertureDescriptor;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.ChatFormatting;
import net.minecraft.client.multiplayer.ClientLevel;

import java.util.Objects;
import java.util.List;
import java.util.ArrayList;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import art.arcane.wormholes.network.client.ClientViewExtensions;
import art.arcane.wormholes.network.client.TravelMessage;
import art.arcane.wormholes.network.client.FxMessage;
import art.arcane.wormholes.network.client.LocalDestination;
import art.arcane.wormholes.network.client.RootSource;
import art.arcane.wormholes.modded.clientview.MinecraftClientViewExtensions;
import art.arcane.wormholes.portal.ApertureKind;

public final class ClientViewSession {
    /** Section content kept after views drop it, so a returning view claims it instead of receiving it again. */
    private static final Logger LOGGER = LoggerFactory.getLogger("Wormholes");
    private final WormholesClientConfig config;
    private final ClientPalette palette;
    private final ClientPlateStore plates;
    private final ClientMeshSections meshes;
    private final Int2ObjectOpenHashMap<ClientPortal> portals;
    private final Int2ObjectOpenHashMap<ApertureDescriptor> meshGeometry = new Int2ObjectOpenHashMap<>();
    private final Int2ObjectOpenHashMap<EnvironmentState> environments = new Int2ObjectOpenHashMap<>();
    private final Int2ObjectOpenHashMap<SideEnvironment> otherSides = new Int2ObjectOpenHashMap<>();
    final PortalGrabInput grab = new PortalGrabInput();
    private final Int2ObjectOpenHashMap<PortalSamples> affinePortals = new Int2ObjectOpenHashMap<>();
    private final Int2ObjectOpenHashMap<ViewStreamMessage.ContentReach> contentReaches = new Int2ObjectOpenHashMap<>();
    private final Int2ObjectOpenHashMap<RootSource> rootSources = new Int2ObjectOpenHashMap<>();
    private final Int2ObjectOpenHashMap<LocalDestination> localDestinations = new Int2ObjectOpenHashMap<>();
    private final Int2ObjectOpenHashMap<String> localRootSources = new Int2ObjectOpenHashMap<>();
    private String localSourceWorld;
    private final PortalOpenings openings = new PortalOpenings();
    private final IntOpenHashSet dirtyPortals;
    private final Int2ObjectOpenHashMap<List<ViewStreamMessage.MeshClaim>> pendingClaims = new Int2ObjectOpenHashMap<>();
    private final Int2IntOpenHashMap cacheSequences = new Int2IntOpenHashMap();
    private final IntArrayList patchedBricks;
    private final int dataVersion;
    private final String brandTag;
    private volatile State state;
    private volatile boolean nativeSelected;
    private final Int2ObjectOpenHashMap<MeshFailure> meshFailures = new Int2ObjectOpenHashMap<>();
    private volatile long caps;
    private BooleanSupplier uncompressedLink = () -> false;
    private volatile ViewStreamMessage.Offer offer;
    private volatile ViewStreamMessage.Accept accept;
    private volatile ViewStreamMessage.DeclineReason declineReason;
    private ViewStreamMessage.ResetReason lastReset;
    private int resets;
    private long ignoredSceneMessages;
    private long protocolFailures;
    private boolean residentLimitReported;

    public ClientViewSession(WormholesClientConfig config, ClientPalette palette, int dataVersion, String brandTag) {
        this.config = Objects.requireNonNull(config, "config");
        this.palette = Objects.requireNonNull(palette, "palette");
        this.plates = new ClientPlateStore(palette);
        this.meshes = new ClientMeshSections(palette);
        this.portals = new Int2ObjectOpenHashMap<>();
        this.dirtyPortals = new IntOpenHashSet();
        this.patchedBricks = new IntArrayList();
        this.dataVersion = dataVersion;
        this.brandTag = brandTag == null ? "" : brandTag;
        this.state = State.INIT;
        this.caps = ViewStreamCapability.ALL;
    }

    /**
     * Advertises each capability only once the client subsystem behind it is ready. The server treats {@code MESH_RENDER}
     * as the native-renderer switch (remote views and seamless travel are only served to sessions that hold it) and only
     * attaches portals, which carry mirror geometry, to sessions holding {@code PLATES}, so the stencil renderer claims both
     * together with {@code REMOTE_VIEW}. The rest of the streamed path waits for the mesh
     * renderer. Configuration-phase transfer has no 1.20.1 counterpart and is never offered.
     */
    public long clientCapabilities() {
        boolean arrivals = Readiness.arrivalPreparation && ClientArrivalPreparation.staged();
        long arrivalBit = arrivals ? ClientViewExtensions.ARRIVAL_PREPARATION : 0L;
        if (config.rendererMode() == WormholesClientConfig.Renderer.BLOCK_PACKETS) {
            return arrivalBit;
        }
        long capabilities = arrivalBit;
        if (Readiness.meshRender) {
            capabilities |= ViewStreamCapability.of(ViewStreamCapability.BRICK_CACHE, ViewStreamCapability.DEST_LIGHT,
                ViewStreamCapability.ENTITY_FRAMES, ViewStreamCapability.ENTITY_EVENTS, ViewStreamCapability.ATMOSPHERE, ViewStreamCapability.ZERO_COPY,
                ViewStreamCapability.VIEW_STATS, ViewStreamCapability.LOCAL_MESH,
                ViewStreamCapability.MESH_REUSE, ViewStreamCapability.AFFINE_PORTALS, ViewStreamCapability.MESH_EMPTY,
                ViewStreamCapability.CONTENT_REACH)
                | ClientViewExtensions.FX_EMITTERS | ClientViewExtensions.PORTAL_GRAB | ClientViewExtensions.PORTAL_GRAB_SNAP
                | ClientViewExtensions.PORTAL_GRAB_CONTROLS;
            if (uncompressedLink.getAsBoolean()) {
                capabilities |= ViewStreamCapability.LINK_UNCOMPRESSED.mask();
            }
        }
        if (Readiness.meshRender || Readiness.remoteView) {
            capabilities |= ViewStreamCapability.of(ViewStreamCapability.MESH_RENDER, ViewStreamCapability.PLATES);
            if (config.clientMirror) {
                capabilities |= ViewStreamCapability.CLIENT_MIRROR.mask();
            }
            if (config.clientRecursion) {
                capabilities |= ViewStreamCapability.CLIENT_RECURSION.mask();
            }
        }
        if (Readiness.remoteView) {
            capabilities |= ClientViewExtensions.REMOTE_VIEW | ClientViewExtensions.ROOT_SOURCE | ClientViewExtensions.LOCAL_DESTINATION;
            if (Readiness.seamlessTravel) {
                capabilities |= ClientViewExtensions.SEAMLESS_TRAVEL;
            }
        }
        return capabilities;
    }

    /** Set by each client subsystem at init once it can serve its capability. All start unready. */
    public static final class Readiness {
        /** Resident levels and the stencil renderer (lanes A and B). */
        public static volatile boolean remoteView;
        /** The streamed mesh renderer (lane C). */
        public static volatile boolean meshRender;
        /** Client seamless crossing (lane D). */
        public static volatile boolean seamlessTravel;
        /** Prepared arrival terrain (lane D with a staging backend). */
        public static volatile boolean arrivalPreparation;

        private Readiness() {
        }
    }

    /** Supplies whether the connection to the server carries frames uncompressed; until set, the link counts as compressed. */
    public void link(BooleanSupplier uncompressed) {
        uncompressedLink = Objects.requireNonNull(uncompressed, "uncompressed");
    }

    public ViewStreamMessage.Hello offer(ViewStreamMessage.Offer received) {
        Objects.requireNonNull(received, "received");
        offer = received;
        declineReason = null;
        state = State.OFFERED;
        return ViewStreamHandshake.clientHello(received, dataVersion, clientCapabilities(), config.maxFrameBytes(),
            LocalPlateHandles.nonce(), brandTag);
    }

    public void accept(ViewStreamMessage.Accept received) {
        Objects.requireNonNull(received, "received");
        accept = received;
        declineReason = null;
        caps = ViewStreamCapability.intersection(received.caps(), clientCapabilities());
        nativeSelected |= ViewStreamCapability.MESH_RENDER.in(caps);
        state = nativeSelected && !ViewStreamCapability.MESH_RENDER.in(caps) ? State.NATIVE_RECOVERING : State.CLIENT_VIEW;
    }

    public void decline(ViewStreamMessage.Decline received) {
        Objects.requireNonNull(received, "received");
        declineReason = received.reason();
        state = nativeSelected ? State.NATIVE_RECOVERING : State.DECLINED;
    }

    public void unanswered() {
        if (state == State.OFFERED) {
            state = nativeSelected ? State.NATIVE_RECOVERING : State.VANILLA;
        }
    }

    public void abandon(Sink sink) {
        Objects.requireNonNull(sink, "sink");
        if (state != State.CLIENT_VIEW && state != State.OFFERED) {
            return;
        }
        state = nativeSelected ? State.NATIVE_RECOVERING : State.VANILLA;
        sink.reset(ViewStreamMessage.ResetReason.PROTOCOL);
        clearPortals();
    }

    public boolean nativeSelected() {
        return nativeSelected;
    }

    public ViewStreamMessage.Hello recoveryHello() {
        return state == State.NATIVE_RECOVERING && offer != null
            ? ViewStreamHandshake.clientHello(offer, dataVersion, clientCapabilities(), config.maxFrameBytes(),
                LocalPlateHandles.nonce(), brandTag)
            : null;
    }

    public MeshFailure meshFailure(int portalKey) {
        return meshFailures.get(portalKey);
    }

    public int unavailableMeshes() {
        return meshFailures.size();
    }

    public boolean handle(ViewStreamMessage message, Sink sink) throws ViewStreamProtocolException {
        Objects.requireNonNull(message, "message");
        Objects.requireNonNull(sink, "sink");
        if (message instanceof ViewStreamMessage.Offer) {
            restart(sink);
            return true;
        }
        if (state == State.NATIVE_RECOVERING && message instanceof ViewStreamMessage.SessionReset reset) {
            reset(reset.reason(), sink);
            return true;
        }
        if (state != State.CLIENT_VIEW) {
            return false;
        }
        meshes.epoch(accept.hashSalt());
        if (nativeSelected && switch (message) {
            case ViewStreamMessage.PlateBegin ignored -> true;
            case ViewStreamMessage.PlateBricks ignored -> true;
            case ViewStreamMessage.PlateEnd ignored -> true;
            case ViewStreamMessage.PlatePatch ignored -> true;
            case ViewStreamMessage.PlateHandle handle -> {
                LocalPlateHandles.take(handle.handle());
                yield true;
            }
            default -> false;
        }) {
            return true;
        }
        try {
            switch (message) {
                case ViewStreamMessage.Extension extension -> extension(extension, sink);
                case ViewStreamMessage.Palette paletteMessage -> palette.apply(paletteMessage);
                case ViewStreamMessage.Portal portal -> portal(portal);
                case ViewStreamMessage.PortalAffine sample -> affine(sample);
                case ViewStreamMessage.PortalDrop drop -> drop(drop.portalKey(), sink);
                case ViewStreamMessage.MeshBegin begin -> meshBegin(begin, sink);
                case ViewStreamMessage.MeshSection section -> meshSection(section, sink);
                case ViewStreamMessage.MeshReuse reuse -> meshReuse(reuse, sink);
                case ViewStreamMessage.MeshEmpty empty -> meshEmpty(empty, sink);
                case ViewStreamMessage.MeshDrop drop -> meshes.drop(drop.portalKey(), drop.generation(), drop.sectionX(), drop.sectionY(), drop.sectionZ());
                case ViewStreamMessage.ContentReach reach -> contentReach(reach);
                case ViewStreamMessage.Environment environment -> {
                    if (portals.containsKey(environment.portalKey())) {
                        environment(environment.portalKey(), environment.environment());
                    } else {
                        ignoredSceneMessages++;
                    }
                }
                case ViewStreamMessage.PlateBegin begin -> begin(begin, sink);
                case ViewStreamMessage.PlateBricks bricks -> plates.bricks(bricks);
                case ViewStreamMessage.PlateEnd end -> attach(plates.end(end));
                case ViewStreamMessage.PlatePatch patch -> patch(patch);
                case ViewStreamMessage.PlateHandle handle -> handle(handle);
                case ViewStreamMessage.SessionReset reset -> reset(reset.reason(), sink);
                case ViewStreamMessage.EntityEvent event -> {
                    if (portals.containsKey(event.portalKey())) {
                        sink.entityEvent(event);
                    } else {
                        ignoredSceneMessages++;
                    }
                }
                case ViewStreamMessage.EntityFrame frame -> {
                    if (portals.containsKey(frame.portalKey())) {
                        sink.entities(crossVersion() ? hostless(frame) : frame);
                    } else {
                        ignoredSceneMessages++;
                    }
                }
                case ViewStreamMessage.Atmosphere atmosphere -> {
                    if (portals.containsKey(atmosphere.portalKey())) {
                        sink.atmosphere(atmosphere);
                    } else {
                        ignoredSceneMessages++;
                    }
                }
                default -> throw new ViewStreamProtocolException("unexpected clientbound " + MinecraftClientViewExtensions.CODEC.name(message));
            }
            ViewStreamMessage.PlateRefused refused = plates.takeRefusal();
            if (refused != null) {
                sink.refused(refused);
            }
        } catch (ViewStreamProtocolException | RuntimeException failure) {
            protocolFailures++;
            throw failure;
        }
        return true;
    }

    public void refuseMesh(int portalKey, int generation, Sink sink) {
        Objects.requireNonNull(sink, "sink");
        ClientMeshSections.View view = meshes.view(portalKey);
        if (view == null || view.generation() != generation) {
            return;
        }
        meshes.remove(portalKey);
        meshFailures.put(portalKey, MeshFailure.RESIDENT_LIMIT);
        if (!residentLimitReported) {
            residentLimitReported = true;
            LOGGER.warn("Native portal {} was sent more sections than its resident limit; native streaming will retry", portalKey);
        }
        ClientPortal portal = portals.get(portalKey);
        if (portal != null) {
            sink.dropped(portal);
        }
        sink.refused(new ViewStreamMessage.PlateRefused(portalKey, generation));
    }

    public void clearPlateContent() {
        plates.clear();
        dirtyPortals.clear();
        patchedBricks.clear();
        for (ClientPortal portal : portals.values()) {
            portal.clearContent();
        }
    }

    public void clearPortals() {
        openings.clear();
        clearStreams();
    }

    private void clearStreams() {
        rootSources.clear();
        localDestinations.clear();
        localRootSources.clear();
        meshFailures.clear();
        cacheSequences.clear();
        pendingClaims.clear();
        meshGeometry.clear();
        environments.clear();
        otherSides.clear();
        grab.held(false);
        affinePortals.clear();
        contentReaches.clear();
        portals.clear();
        plates.clear();
        meshes.clear();
        dirtyPortals.clear();
    }

    public State state() {
        return state;
    }

    public boolean active() {
        return state == State.CLIENT_VIEW;
    }

    public boolean managesVanillaPortal(int x, int y, int z) {
        if (!active()) {
            return false;
        }
        for (ClientPortal portal : portals.values()) {
            ApertureDescriptor geometry = portal.geometry();
            if (!portal.nested() && geometry.kind() == ApertureKind.VANILLA_REPLACEMENT
                && geometry.containsCell(x, y, z)) {
                return true;
            }
        }
        return false;
    }

    public int offeredWire() {
        ViewStreamMessage.Offer current = offer;
        return current == null ? 0 : current.wire();
    }

    public boolean crossVersion() {
        ViewStreamMessage.Offer current = offer;
        return current != null && current.mcDataVersion() != dataVersion;
    }

    private static ViewStreamMessage.EntityFrame hostless(ViewStreamMessage.EntityFrame frame) {
        List<EntitySnapshot> entities = new ArrayList<>(frame.entities().size());
        for (EntitySnapshot entity : frame.entities()) {
            entities.add(entity.withoutHostData());
        }
        return new ViewStreamMessage.EntityFrame(frame.portalKey(), frame.entitySeq(), entities, frame.presentIds(), frame.presence());
    }

    public ConnectionStatus connectionStatus() {
        if (active()) {
            return ConnectionStatus.CONNECTED;
        }
        ViewStreamMessage.Offer current = offer;
        if (declineReason == ViewStreamMessage.DeclineReason.WIRE_MISMATCH
            || declineReason == ViewStreamMessage.DeclineReason.DATA_VERSION_MISMATCH
            || current != null && current.wire() != ViewStreamLimits.WIRE_VERSION) {
            return ConnectionStatus.MISMATCH;
        }
        return ConnectionStatus.DISCONNECTED;
    }

    public long caps() {
        return caps;
    }

    public boolean has(ViewStreamCapability capability) {
        return capability.in(caps);
    }

    public boolean has(long capability) {
        return (caps & capability) != 0L;
    }

    public ViewStreamMessage.Accept acceptMessage() {
        return accept;
    }

    public ViewStreamMessage.DeclineReason declineReason() {
        return declineReason;
    }

    public ViewStreamMessage.ResetReason lastReset() {
        return lastReset;
    }

    public int resets() {
        return resets;
    }

    public long ignoredSceneMessages() {
        return ignoredSceneMessages;
    }

    public long protocolFailures() {
        return protocolFailures;
    }

    public ClientPalette palette() {
        return palette;
    }

    public int memoryMb() {
        return (int) Math.min(65535L, (plates.bytes() + meshes.bytes() + 1048575L) / 1048576L);
    }

    public void cacheClaims(int portalKey, List<ViewStreamMessage.MeshClaim> claims) {
        if (!claims.isEmpty() && meshes.view(portalKey) != null && has(ViewStreamCapability.MESH_REUSE)) {
            pendingClaims.computeIfAbsent(portalKey, ignored -> new ArrayList<>()).addAll(claims);
        }
    }

    public void flushCached(Consumer<ViewStreamMessage> sender) {
        if (!active() || !has(ViewStreamCapability.MESH_REUSE)) {
            return;
        }
        int remaining = 4;
        for (int key : pendingClaims.keySet().toIntArray()) {
            ClientMeshSections.View view = meshes.view(key);
            List<ViewStreamMessage.MeshClaim> claims = pendingClaims.get(key);
            if (view == null) {
                pendingClaims.remove(key);
                continue;
            }
            if (remaining-- == 0) {
                break;
            }
            int count = Math.min(claims.size(), ViewStreamMessage.MeshCached.MAX_CLAIMS);
            sender.accept(new ViewStreamMessage.MeshCached(key, view.generation(), nextCacheSequence(key), true, claims.subList(0, count)));
            claims.subList(0, count).clear();
            if (claims.isEmpty()) {
                pendingClaims.remove(key);
            }
        }
    }

    public ClientMeshSections meshes() {
        return meshes;
    }

    public EnvironmentState environment(int portalKey) {
        return environments.get(portalKey);
    }

    public String localDestinationWorld(int portalKey) {
        ClientPortal portal = portals.get(portalKey);
        LocalDestination destination = localDestinations.get(portalKey);
        return has(ClientViewExtensions.LOCAL_DESTINATION) && portal != null && destination != null
            && destination.geometryRevision() == portal.geometryRevision() ? destination.destinationWorld() : null;
    }

    public ClientPlateStore plates() {
        return plates;
    }

    public Int2ObjectOpenHashMap<ClientPortal> portals() {
        return portals;
    }

    public ClientPortal portal(int portalKey) {
        return portals.get(portalKey);
    }

    public ViewStreamMessage.PortalAffine affine(int portalKey) {
        PortalSamples samples = affinePortals.get(portalKey);
        return samples == null ? null : samples.latest();
    }

    private long frameTime;

    long frameTime() {
        return frameTime;
    }

    public void beginRenderFrame() {
        frameTime = System.nanoTime();
    }

    public ViewStreamMessage.PortalAffine renderAffine(int portalKey) {
        PortalSamples samples = affinePortals.get(portalKey);
        return samples == null ? null : samples.render(frameTime);
    }

    boolean hasMovingSurfaces() {
        return !affinePortals.isEmpty();
    }

    ViewStreamMessage.PortalAffine affine(ApertureDescriptor surface, String sourceWorld) {
        if (!affinePortals.isEmpty()) {
            for (var entry : affinePortals.int2ObjectEntrySet()) {
                var portal = portals.get(entry.getIntKey());
                if (portal != null && !portal.nested() && SeamlessCrossCheck.sameSurface(surface, portal.geometry())
                    && sourceWorld.equals(rootSourceWorld(entry.getIntKey()))) {
                    return entry.getValue().latest();
                }
            }
        }
        return null;
    }

    /** Blocks past the aperture the current mesh generation holds real content for, or {@link Integer#MAX_VALUE} when unknown. */
    public int contentReach(int portalKey) {
        ViewStreamMessage.ContentReach reach = contentReaches.get(portalKey);
        ClientMeshSections.View view = meshes.view(portalKey);
        return reach == null || view == null || view.generation() != reach.generation() ? Integer.MAX_VALUE : reach.blocks();
    }

    public void bindSourceWorld(String sourceWorld) {
        localSourceWorld = Objects.requireNonNull(sourceWorld, "sourceWorld");
        if (!has(ClientViewExtensions.ROOT_SOURCE)) {
            for (ClientPortal portal : portals.values()) {
                if (!portal.nested()) {
                    localRootSources.putIfAbsent(portal.portalKey(), localSourceWorld);
                }
            }
        }
    }

    public boolean matchesSource(int portalKey, ClientLevel level) {
        return level != null && level.dimension().location().toString().equals(rootSourceWorld(portalKey));
    }

    public String rootSourceWorld(int portalKey) {
        for (int remaining = portals.size(); remaining > 0; remaining--) {
            ClientPortal portal = portals.get(portalKey);
            if (portal == null) {
                return null;
            }
            int parent = portal.geometry().parentPortalKey();
            if (parent == 0) {
                if (!has(ClientViewExtensions.ROOT_SOURCE)) {
                    return localRootSources.get(portalKey);
                }
                RootSource source = rootSources.get(portalKey);
                return source != null && source.geometryRevision() == portal.geometryRevision() ? source.sourceWorld() : null;
            }
            portalKey = parent;
        }
        return null;
    }

    public IntOpenHashSet dirtyPortals() {
        return dirtyPortals;
    }

    public WormholesClientConfig config() {
        return config;
    }

    public int dataVersion() {
        return dataVersion;
    }

    private void extension(ViewStreamMessage.Extension extension, Sink sink) throws ViewStreamProtocolException {
        switch (extension.payload()) {
            case PortalGrabExtension.Gesture gesture -> {
                if (!has(ClientViewExtensions.PORTAL_GRAB) || !gesture.reply()) {
                    throw new ViewStreamProtocolException("Unexpected portal grab state");
                }
                if (gesture.action() == PortalGrabExtension.Action.OUTLINE) {
                    if (!has(ClientViewExtensions.PORTAL_GRAB_CONTROLS)) {
                        throw new ViewStreamProtocolException("Unexpected grab outline");
                    }
                    grab.outline(gesture.pose(), System.nanoTime());
                } else {
                    grab.held(gesture.action() == PortalGrabExtension.Action.HELD);
                }
            }
            case RootSource source -> rootSource(source);
            case LocalDestination destination -> localDestination(destination);
            case TravelMessage ignored -> {
            }
            case FxMessage.Fx fx -> {
                if (fx.portalKey() == FxMessage.WORLD_FX_KEY || portals.containsKey(fx.portalKey())) {
                    sink.fx(fx);
                } else {
                    ignoredSceneMessages++;
                }
            }
            default -> throw new ViewStreamProtocolException("unexpected clientbound extension " + extension.id());
        }
    }

    private int nextCacheSequence(int portalKey) {
        int sequence = cacheSequences.get(portalKey) + 1;
        cacheSequences.put(portalKey, sequence);
        return sequence;
    }

    private void affine(ViewStreamMessage.PortalAffine sample) throws ViewStreamProtocolException {
        if (!has(ViewStreamCapability.AFFINE_PORTALS) || !has(ViewStreamCapability.MESH_RENDER)) {
            throw new ViewStreamProtocolException("Affine portal rendering was not negotiated");
        }
        if (!portals.containsKey(sample.portalKey())) {
            ignoredSceneMessages++;
            return;
        }
        affinePortals.computeIfAbsent(sample.portalKey(), (int key) -> new PortalSamples()).accept(sample, System.nanoTime());
    }

    private void contentReach(ViewStreamMessage.ContentReach reach) throws ViewStreamProtocolException {
        if (!has(ViewStreamCapability.CONTENT_REACH)) {
            throw new ViewStreamProtocolException("Content reach was not negotiated");
        }
        if (portals.containsKey(reach.portalKey())) {
            contentReaches.put(reach.portalKey(), reach);
        } else {
            ignoredSceneMessages++;
        }
    }

    private void portal(ViewStreamMessage.Portal message) throws ViewStreamProtocolException {
        if (!message.geometry().valid()) {
            throw new ViewStreamProtocolException("invalid geometry for portal " + message.portalKey());
        }
        ClientPortal portal = portals.get(message.portalKey());
        if (message.geometry().parentPortalKey() == 0 && !has(ClientViewExtensions.ROOT_SOURCE) && localSourceWorld != null) {
            localRootSources.putIfAbsent(message.portalKey(), localSourceWorld);
        }
        if (portal == null) {
            portal = new ClientPortal(message.portalKey(), message.geometry(), message.geometryRevision(), config.hysteresisBlocks);
            portal.open(config.openAnimation());
            if (!has(ClientViewExtensions.ROOT_SOURCE)) {
                openings.show(portal, localSourceWorld);
            }
            portal.coating(message.coating());
            portals.put(message.portalKey(), portal);
            return;
        }
        if (portal.geometryRevision() != message.geometryRevision()) {
            affinePortals.remove(message.portalKey());
        }
        portal.geometry(message.geometry(), message.geometryRevision());
        portal.coating(message.coating());
        if (portal.contentDirty()) {
            dirtyPortals.add(portal.portalKey());
        }
    }

    private void drop(int portalKey, Sink sink) {
        ClientPortal closing = portals.get(portalKey);
        if (closing != null && !closing.nested()) {
            String world = rootSourceWorld(portalKey);
            if (world == null || localSourceWorld == null || world.equals(localSourceWorld)) {
                openings.close(closing, world);
                if (config.portalDissolveOnClose) {
                    sink.closing(closing);
                }
            }
        }
        rootSources.remove(portalKey);
        localDestinations.remove(portalKey);
        localRootSources.remove(portalKey);
        cacheSequences.remove(portalKey);
        pendingClaims.remove(portalKey);
        meshFailures.remove(portalKey);
        meshGeometry.remove(portalKey);
        environments.remove(portalKey);
        otherSides.remove(portalKey);
        affinePortals.remove(portalKey);
        contentReaches.remove(portalKey);
        ClientPortal portal = portals.remove(portalKey);
        plates.drop(portalKey);
        meshes.remove(portalKey);
        dirtyPortals.remove(portalKey);
        if (portal != null) {
            sink.dropped(portal);
        }
    }

    private void localDestination(LocalDestination destination) throws ViewStreamProtocolException {
        if (!has(ClientViewExtensions.LOCAL_DESTINATION)) {
            throw new ViewStreamProtocolException("Portal local destination was not negotiated");
        }
        ClientPortal portal = portals.get(destination.portalKey());
        if (portal == null || destination.geometryRevision() < portal.geometryRevision()) {
            ignoredSceneMessages++;
            return;
        }
        if (destination.geometryRevision() != portal.geometryRevision()) {
            throw new ViewStreamProtocolException("Portal local destination does not match current geometry");
        }
        LocalDestination previous = localDestinations.get(destination.portalKey());
        if (previous != null && previous.geometryRevision() == destination.geometryRevision()
            && !previous.destinationWorld().equals(destination.destinationWorld())) {
            throw new ViewStreamProtocolException("Portal local destination changed within its geometry revision");
        }
        localDestinations.put(destination.portalKey(), destination);
    }

    private void rootSource(RootSource source) throws ViewStreamProtocolException {
        if (!has(ClientViewExtensions.ROOT_SOURCE)) {
            throw new ViewStreamProtocolException("Portal root source was not negotiated");
        }
        ClientPortal portal = portals.get(source.portalKey());
        if (portal == null || source.geometryRevision() < portal.geometryRevision()) {
            ignoredSceneMessages++;
            return;
        }
        if (portal.geometry().parentPortalKey() != 0 || portal.geometryRevision() != source.geometryRevision()) {
            throw new ViewStreamProtocolException("Portal root source does not match current geometry");
        }
        RootSource previous = rootSources.get(source.portalKey());
        if (previous != null && !previous.sourceWorld().equals(source.sourceWorld())) {
            throw new ViewStreamProtocolException("Portal root source changed within its lifetime");
        }
        rootSources.put(source.portalKey(), source);
        if (previous == null) {
            openings.show(portal, source.sourceWorld());
        }
    }

    private void meshBegin(ViewStreamMessage.MeshBegin message, Sink sink) throws ViewStreamProtocolException {
        ClientPortal portal = portals.get(message.portalKey());
        if (portal == null) {
            ignoredSceneMessages++;
            return;
        }
        if (message.carriedFrom() != 0
            && meshes.carry(message.portalKey(), message.carriedFrom(), message.generation(), message.bounds(), message.maxResidentSections())) {
            cacheSequences.remove(message.portalKey());
            pendingClaims.remove(message.portalKey());
            meshGeometry.put(message.portalKey(), portal.geometry());
            meshFailures.remove(message.portalKey());
            EnvironmentState environment = environments.get(message.portalKey());
            if (environment != null) {
                environment(message.portalKey(), environment);
            }
            return;
        }
        ApertureDescriptor previous = meshGeometry.get(message.portalKey());
        boolean sameContent = previous != null && previous.sameContentSurface(portal.geometry());
        boolean retain = sameContent && portal.geometry().mirror()
            && has(ViewStreamCapability.LOCAL_MESH) && environments.containsKey(message.portalKey());
        boolean sideFlip = sameContent && !retain && previous.frontSide() != portal.geometry().frontSide();
        boolean begun = retain
            ? meshes.retainLocal(message.portalKey(), message.generation(), message.bounds(), message.maxResidentSections())
            : meshes.begin(message.portalKey(), message.generation(), message.bounds(), message.maxResidentSections());
        if (begun) {
            cacheSequences.remove(message.portalKey());
            pendingClaims.remove(message.portalKey());
            meshGeometry.put(message.portalKey(), portal.geometry());
            meshFailures.remove(message.portalKey());
            if (!retain) {
                EnvironmentState leaving = environments.remove(message.portalKey());
                SideEnvironment returning = otherSides.remove(message.portalKey());
                if (sideFlip) {
                    if (leaving != null) {
                        otherSides.put(message.portalKey(), new SideEnvironment(previous.frontSide(), leaving));
                    }
                    if (returning != null && returning.frontSide() == portal.geometry().frontSide()) {
                        environment(message.portalKey(), returning.environment());
                    }
                }
            }
            sink.meshStarted(portal);
            plates.drop(message.portalKey());
        }
    }

    /**
     * Binds a portal's destination environment, which keys the section history with the viewed side. A side flip rebinds
     * the side's last environment at once, so its sections, claims and retained meshes come back before the server's
     * capture of it does.
     */
    private void environment(int portalKey, EnvironmentState environment) {
        environments.put(portalKey, environment);
        if (!has(ViewStreamCapability.MESH_REUSE)) {
            return;
        }
        ApertureDescriptor geometry = portals.get(portalKey).geometry();
        // Sections at the plane hold different content for each viewed side, so each side keeps its own history.
        long target = geometry.mirror() || geometry.frontSide() ? geometry.targetIdentity() : ~geometry.targetIdentity();
        ClientMeshSections.Identity binding = new ClientMeshSections.Identity(environment, accept.hashSalt(), target);
        ClientMeshSections.View view = meshes.view(portalKey);
        ClientMeshSections.Identity previous = view == null ? null : view.identity();
        if (previous != null && !previous.equals(binding)) {
            pendingClaims.remove(portalKey);
        }
        cacheClaims(portalKey, meshes.bind(portalKey, binding));
    }

    private record SideEnvironment(boolean frontSide, EnvironmentState environment) {
    }

    private void meshSection(ViewStreamMessage.MeshSection message, Sink sink) throws ViewStreamProtocolException {
        ClientMeshSections.Result result = meshes.put(message);
        if (result == ClientMeshSections.Result.REFUSED) {
            refuseMesh(message.portalKey(), message.generation(), sink);
        } else if (result == ClientMeshSections.Result.APPLIED || result == ClientMeshSections.Result.DUPLICATE) {
            sink.meshAck(new ViewStreamMessage.MeshAck(message.portalKey(), message.generation(), message.sectionX(), message.sectionY(),
                message.sectionZ(), message.revision()));
        }
    }

    private void meshEmpty(ViewStreamMessage.MeshEmpty message, Sink sink) throws ViewStreamProtocolException {
        if (!has(ViewStreamCapability.MESH_EMPTY)) {
            throw new ViewStreamProtocolException("Empty mesh sections were not negotiated");
        }
        ClientMeshSections.View view = meshes.view(message.portalKey());
        if (view == null || view.generation() != message.generation()) {
            return;
        }
        for (ViewStreamMessage.EmptySection section : message.sections()) {
            if (meshes.put(section.section(message.portalKey(), message.generation())) == ClientMeshSections.Result.REFUSED) {
                refuseMesh(message.portalKey(), message.generation(), sink);
                return;
            }
        }
    }

    private void meshReuse(ViewStreamMessage.MeshReuse message, Sink sink) throws ViewStreamProtocolException {
        if (!has(ViewStreamCapability.MESH_REUSE)) {
            return;
        }
        ClientMeshSections.Result result = meshes.reuse(message);
        if (result == ClientMeshSections.Result.DUPLICATE) {
            sink.meshAck(new ViewStreamMessage.MeshAck(message.portalKey(), message.generation(), message.sectionX(),
                message.sectionY(), message.sectionZ(), message.revision()));
        } else if (result == ClientMeshSections.Result.MISSING) {
            ViewStreamMessage.MeshClaim missing = new ViewStreamMessage.MeshClaim(message.sectionX(), message.sectionY(),
                message.sectionZ(), message.hash());
            List<ViewStreamMessage.MeshClaim> claims = pendingClaims.get(message.portalKey());
            if (claims != null) {
                claims.removeIf(missing::equals);
                if (claims.isEmpty()) {
                    pendingClaims.remove(message.portalKey());
                }
            }
            sink.meshCached(new ViewStreamMessage.MeshCached(message.portalKey(), message.generation(),
                nextCacheSequence(message.portalKey()), false, List.of(missing)));
        }
    }

    private void begin(ViewStreamMessage.PlateBegin begin, Sink sink) throws ViewStreamProtocolException {
        ViewStreamMessage.BrickMiss.Plate miss = plates.begin(begin);
        if (miss != null && has(ViewStreamCapability.BRICK_CACHE)) {
            sink.brickMiss(miss);
        }
    }

    private void handle(ViewStreamMessage.PlateHandle message) {
        PlateHandoff<BlockState> handoff = LocalPlateHandles.take(message.handle());
        attach(plates.handle(message, handoff));
    }

    private void attach(ClientPlate plate) {
        ClientPortal portal = owner(plate);
        if (portal != null) {
            portal.plate(plate);
        }
    }

    private void patch(ViewStreamMessage.PlatePatch message) throws ViewStreamProtocolException {
        patchedBricks.clear();
        ClientPlate plate = plates.patch(message, patchedBricks);
        ClientPortal portal = owner(plate);
        if (portal != null) {
            portal.patch(plate, patchedBricks);
        }
    }

    private ClientPortal owner(ClientPlate plate) {
        if (plate == null) {
            return null;
        }
        ClientPortal portal = portals.get(plate.portalKey());
        if (portal == null) {
            plates.drop(plate.portalKey());
            return null;
        }
        dirtyPortals.add(portal.portalKey());
        return portal;
    }

    private void restart(Sink sink) {
        sink.restarted();
        clearPortals();
        palette.reset();
    }

    private void reset(ViewStreamMessage.ResetReason reason, Sink sink) {
        lastReset = reason;
        resets++;
        sink.reset(reason);
        if (reason == ViewStreamMessage.ResetReason.DIMENSION) {
            clearStreams();
        } else {
            clearPortals();
        }
        if (reason == ViewStreamMessage.ResetReason.DISABLED) {
            nativeSelected = false;
            state = State.VANILLA;
        } else if (reason == ViewStreamMessage.ResetReason.PROTOCOL || reason == ViewStreamMessage.ResetReason.OVERLOAD) {
            state = nativeSelected ? State.CLIENT_VIEW : State.VANILLA;
        }
    }

    public enum MeshFailure {
        RESIDENT_LIMIT
    }

    public enum State {
        INIT,
        OFFERED,
        CLIENT_VIEW,
        NATIVE_RECOVERING,
        VANILLA,
        DECLINED
    }

    public enum ConnectionStatus {
        CONNECTED("Connected", ChatFormatting.GREEN),
        MISMATCH("Mismatch", ChatFormatting.YELLOW),
        DISCONNECTED("Disconnected", ChatFormatting.RED);

        private final String debugLine;

        ConnectionStatus(String label, ChatFormatting color) {
            debugLine = ChatFormatting.GOLD + "Wormholes: " + color + label + ChatFormatting.RESET;
        }

        public String debugLine() {
            return debugLine;
        }
    }

    public interface Sink {
        void meshStarted(ClientPortal portal);

        void meshAck(ViewStreamMessage.MeshAck ack);

        void meshCached(ViewStreamMessage.MeshCached cached);

        void brickMiss(ViewStreamMessage.BrickMiss.Plate plate);

        void refused(ViewStreamMessage.PlateRefused refused);

        // The source dimension and affine placement are still available here.
        default void closing(ClientPortal portal) {
        }

        void dropped(ClientPortal portal);

        void reset(ViewStreamMessage.ResetReason reason);

        void restarted();

        void entities(ViewStreamMessage.EntityFrame frame);

        default void entityEvent(ViewStreamMessage.EntityEvent event) {
        }

        void fx(FxMessage.Fx fx);

        void atmosphere(ViewStreamMessage.Atmosphere atmosphere);
    }
}
