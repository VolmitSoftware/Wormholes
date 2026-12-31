package art.arcane.wormholes.modded.client;

import art.arcane.wormholes.modded.gravity.PortalGravity;
import art.arcane.wormholes.WormholesBuild;
import art.arcane.wormholes.modded.client.menu.ClientMenus;
import art.arcane.wormholes.modded.client.render.ClientPortalRenderer;
import art.arcane.wormholes.modded.client.render.PortalFrameStats;
import art.arcane.wormholes.modded.client.render.stencil.PortalBackends;
import art.arcane.wormholes.modded.client.render.stencil.PortalViewRenderer;
import art.arcane.wormholes.modded.client.render.stencil.PortalViews;

import art.arcane.optics.stream.ViewStreamCapability;
import art.arcane.optics.stream.ViewStreamMessage;
import art.arcane.optics.stream.ViewStreamProtocolException;
import art.arcane.optics.fidelity.BlockEntitySample;
import net.minecraft.SharedConstants;
import net.minecraft.client.Camera;
import net.minecraft.client.ClientBrandRetriever;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import art.arcane.wormholes.modded.MinecraftConnections;
import net.minecraft.client.gui.components.debug.DebugScreenEntryStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import art.arcane.wormholes.modded.clientview.MinecraftClientViewExtensions;
import art.arcane.wormholes.network.client.ClientViewExtensions;
import art.arcane.wormholes.network.client.TravelExtension;
import art.arcane.wormholes.network.client.TravelMessage;
import art.arcane.wormholes.network.client.ArrivalExtension;
import art.arcane.wormholes.network.client.ArrivalMessage;
import art.arcane.optics.aperture.ApertureDescriptor;

public final class WormholesClient {
    private static final Logger LOGGER = LoggerFactory.getLogger("Wormholes");
    private static volatile WormholesClient instance;

    private final WormholesClientConfig config;
    private final Path configDirectory;
    private final ClientViewStats stats;
    private final ClientSeamlessTravel seamlessTravel;
    private final ClientArrivalPreparation arrivals;
    private final PortalViews portalViews;
    private final ClientLocalMeshSources localMeshes;
    private final ClientMeshViews meshViews = new ClientMeshViews();
    private final ClientReflectionEntity reflections;
    private final Consumer<byte[]> sender;
    private final ClientViewOutbound outbound;
    private final int dataVersion;
    private final String brandTag;
    private volatile ClientViewSession session;
    private volatile ClientViewReceiver receiver;
    private ClientViewTick tick;
    private ClientLevel attachedLevel;
    private ClientLevelSurface attachedSurface;
    private final WormholesDebugScreen debugScreen = new WormholesDebugScreen(this::debugStatus, this::detailLines);
    private long ticks;
    private boolean debugRegistered;
    private boolean debugEnabled;

    private WormholesClient(WormholesClientConfig config, Path configDirectory, Consumer<byte[]> sender) {
        this.config = Objects.requireNonNull(config, "config");
        this.configDirectory = Objects.requireNonNull(configDirectory, "configDirectory");
        this.sender = Objects.requireNonNull(sender, "sender");
        this.outbound = new ClientViewOutbound(this::sendNow, System::nanoTime);
        this.stats = new ClientViewStats();
        Consumer<TravelMessage> travel = message -> send(TravelExtension.INSTANCE.wrap(message));
        this.seamlessTravel = new ClientSeamlessTravel(travel, new ResidentLevels(travel, config.residentLevelMemoryBytes()));
        this.localMeshes = new ClientLocalMeshSources(this::send, seamlessTravel.residents()::retained);
        Consumer<ArrivalMessage> arrivalReplies = message -> send(ArrivalExtension.INSTANCE.wrap(message));
        this.arrivals = new ClientArrivalPreparation(arrivalReplies, config.residentLevelMemoryBytes());
        this.arrivals.otherMemory(() -> seamlessTravel.residents().bytes());
        this.seamlessTravel.residents().otherMemory(arrivals::bytes);
        this.portalViews = new PortalViews(seamlessTravel.residents());
        this.reflections = new ClientReflectionEntity();
        this.dataVersion = SharedConstants.getCurrentVersion().dataVersion().version();
        this.brandTag = ClientBrandRetriever.getClientModName();
        freshSession();
    }

    public static WormholesClient initialize(Path configDirectory, Consumer<byte[]> sender) {
        WormholesClient client = new WormholesClient(WormholesClientConfig.load(configDirectory), configDirectory, sender);
        instance = client;
        PortalGravity.hold(entity -> {
            WormholesClient current = instance;
            return current != null && current.seamlessTravel().holdsGravity(entity);
        });
        LOGGER.info("Wormholes ClientView client ready (renderer={}, bulk writes {})", client.config.renderer, client.config.bulkWrite);
        return client;
    }

    public static WormholesClient instance() {
        return instance;
    }

    public static void chunkReplaced(LevelChunk chunk) {
        WormholesClient client = instance;
        if (client != null) {
            client.reapplyChunk(chunk);
        }
    }

    public static boolean activeLevel(ClientLevel level) {
        WormholesClient client = instance;
        return (client == null ? Minecraft.getInstance().level : client.seamlessTravel.residents().activeLevel()) == level;
    }

    public static void reconfiguring() {
        WormholesClient client = instance;
        if (client != null) {
            client.disconnected();
        }
    }

    public static void chunkBlockEntitiesReplaced(LevelChunk chunk) {
        WormholesClient client = instance;
        if (client != null) {
            client.rebuildBlockEntities(chunk);
        }
    }

    public static void blockChanged(Object level, BlockPos position) {
        WormholesClient client = instance;
        if (client != null) {
            client.tick.blockChanged(level, position.getX(), position.getY(), position.getZ());
            PortalViewRenderer.instance().reuse().levelChanged(level);
            client.localMeshes.blockChanged(level, position);
        }
    }

    public static void localChunkChanged(ClientLevel level, int x, int z) {
        WormholesClient client = instance;
        if (client != null) {
            PortalViewRenderer.instance().reuse().levelChanged(level);
            client.localMeshes.chunkChanged(level, x, z);
            client.seamlessTravel.residents().columnChanged(level, x, z);
        }
    }

    public static void localSectionChanged(ClientLevel level, int x, int y, int z) {
        Minecraft minecraft = Minecraft.getInstance();
        if (!minecraft.isSameThread()) {
            minecraft.execute(() -> localSectionChanged(level, x, y, z));
            return;
        }
        WormholesClient client = instance;
        if (client != null) {
            PortalViewRenderer.instance().reuse().levelChanged(level);
            client.localMeshes.blockChanged(level, new BlockPos(x << 4, y << 4, z << 4));
        }
    }

    public static void localLightChanged(ClientLevel level, SectionPos position) {
        Minecraft minecraft = Minecraft.getInstance();
        if (!minecraft.isSameThread()) {
            minecraft.execute(() -> localLightChanged(level, position));
            return;
        }
        WormholesClient client = instance;
        if (client != null) {
            PortalViewRenderer.instance().reuse().levelChanged(level);
            client.localMeshes.blockChanged(level, position.origin());
        }
    }

    public ClientSeamlessTravel seamlessTravel() {
        return seamlessTravel;
    }

    public ClientArrivalPreparation arrivals() {
        return arrivals;
    }

    public PortalViews portalViews() {
        return portalViews;
    }

    public boolean viewsAttachedTo(ClientLevel level) {
        return attachedLevel == level;
    }

    public boolean managesVanillaPortal(ClientLevel level, BlockPos position) {
        return attachedLevel == level && session.managesVanillaPortal(position.getX(), position.getY(), position.getZ());
    }

    public void dropProjectedEntities(ApertureDescriptor geometry) {
        ClientProjectedEntities entities = tick == null ? null : tick.entities();
        if (entities == null) {
            return;
        }
        for (ClientPortal portal : session.portals().values()) {
            if (!portal.nested() && portal.geometry().sameSurface(geometry)) {
                entities.drop(portal.portalKey());
            }
        }
    }

    public ClientLocalMeshSources localMeshes() {
        return localMeshes;
    }

    public void receive(byte[] payload, Consumer<byte[]> reply) {
        receiver.receive(payload, reply == null ? sender : reply);
    }

    public void connected() {
        seamlessTravel.clear();
        arrivals.clear();
        if (session.state() == ClientViewSession.State.VANILLA || session.state() == ClientViewSession.State.DECLINED) {
            return;
        }
        if (attachedLevel != null) {
            detach();
        }
    }

    public void disconnected() {
        Minecraft minecraft = Minecraft.getInstance();
        if (!minecraft.isSameThread()) {
            minecraft.execute(this::disconnected);
            return;
        }
        seamlessTravel.clear();
        portalViews.clear();
        arrivals.clear();
        PortalViewRenderer.instance().clear();
        PortalBackends.terrain().disconnected();
        detach();
        meshViews.clear();
        freshSession();
    }

    public void tick(Minecraft minecraft) {
        ticks++;
        outbound.flush();
        ClientPortalRenderer.instance().finishBuilds();
        seamlessTravel.tick();
        arrivals.tick();
        tick.effectsActive(!minecraft.isPaused() && minecraft.isWindowActive());
        ClientLevel level = minecraft.level;
        if (level == null) {
            if (attachedLevel != null) {
                detach();
            }
            tick.tick(0.0D, 0.0D, 0.0D, 0.0D, 0.0D, 0.0D, System.currentTimeMillis());
            return;
        }
        attach(level);
        attachedSurface.refreshLight();
        registerDebugEntry(minecraft);
        LocalPlayer player = minecraft.player;
        Camera camera = ClientRenderAccess.mainCamera(minecraft);
        Vec3 eye = camera.isInitialized() ? camera.position() : player == null ? Vec3.ZERO : player.getEyePosition();
        Vec3 velocity = player == null ? Vec3.ZERO : player.getDeltaMovement();
        tick.tick(eye.x, eye.y, eye.z, velocity.x, velocity.y, velocity.z, System.currentTimeMillis());
        try {
            localMeshes.update(session, level, eye.x, eye.y, eye.z);
        } catch (ViewStreamProtocolException failure) {
            LOGGER.warn("Unable to capture local mirror sections", failure);
        }
        meshViews.update(session, level, seamlessTravel::landing);
        meshViews.tick(camera);
        reflections.tick(level, player, minecraft.getConnection(), session, tick,
            config.selfReflection && session.active() && session.has(ViewStreamCapability.CLIENT_MIRROR));
    }

    /**
     * Attaches the views to {@code level}. A seamless switch calls this as it changes the level, so views rooted there draw
     * from the first frame after the switch instead of the first tick.
     */
    void attach(ClientLevel level) {
        if (attachedLevel != level) {
            // The old level can render through the return portal before the next tick.
            // Remove mirror copies while its world-visibility filter still applies.
            reflections.clear();
            Minecraft minecraft = Minecraft.getInstance();
            ClientLevelSurface surface = new ClientLevelSurface(level, config.bulkWrite);
            tick.attach(level, surface, new ClientLevelScene(level, minecraft::getConnection));
            ClientLevel previous = attachedLevel;
            attachedLevel = level;
            attachedSurface = surface;
            // Roots in other dimensions are already prepared on their landing level. When both
            // levels share a dimension, their scenes still point to the outgoing copy until a tick.
            if (previous != null && previous.dimension().equals(level.dimension()) && session.active()) {
                meshViews.update(session, level, seamlessTravel::landing);
            }
        }
    }

    public String debugLine() {
        return String.join(" ", detailSections());
    }

    public List<String> debugSummary() {
        return debugScreen.summary(ticks);
    }

    public List<String> debugDetail() {
        return debugScreen.detail(ticks);
    }

    public WormholesClientConfig config() {
        return config;
    }

    /** Normalizes the settings changed in place and writes them to the client config file. */
    public void saveConfig() {
        config.normalize();
        config.save(configDirectory);
    }

    public ClientViewSession session() {
        return session;
    }

    public ClientViewReceiver receiver() {
        return receiver;
    }

    public ClientViewTick tickState() {
        return tick;
    }

    public ClientViewStats stats() {
        return stats;
    }

    public int outboundPending() {
        return outbound.pending();
    }

    public ClientMeshViews meshViews() {
        return meshViews;
    }

    public ClientReflectionEntity reflections() {
        return reflections;
    }

    private WormholesDebugStatus debugStatus() {
        ClientViewSession current = session;
        WormholesDebugStatus.Protocols protocols = new WormholesDebugStatus.Protocols(current.offeredWire(), current.active(),
            current.active() && current.has(ClientViewExtensions.SEAMLESS_TRAVEL), ClientMenus.version());
        WormholesDebugStatus.Activity activity = new WormholesDebugStatus.Activity(seamlessTravel.armedCount(),
            PortalViewRenderer.instance().drawnViews() + ClientPortalRenderer.instance().drawnViews(), current.portals().size(),
            seamlessTravel.residents().count(), seamlessTravel.travelState());
        return new WormholesDebugStatus(current.connectionStatus(), WormholesBuild.version(), ClientMenus.server().orElse(null),
            protocols, activity);
    }

    private List<String> detailLines() {
        return WormholesDebugLines.wrap(detailSections());
    }

    private List<String> detailSections() {
        ClientViewSession current = session;
        ClientViewTick state = tick;
        ProjectionOverlay overlay = state == null ? null : state.overlay();
        String view = "ClientView: " + current.state()
            + " plates=" + current.memoryMb() + "MiB unavailable=" + current.unavailableMeshes()
            + " overlay=" + (overlay == null ? 0 : overlay.size()) + " outbound=" + outbound.pending();
        String stream = "Stream: frames=" + stats.framesReceived() + " bytes=" + stats.bytesReceived()
            + " sweep=" + stats.sweepMicrosP50() + "us apply=" + stats.applyMicrosP50() + "us"
            + " unknown=" + current.palette().unknownStates()
            + " entities=" + (state == null || state.entities() == null ? 0 : state.entities().spawned())
            + " fx=" + (state == null || state.fx() == null ? 0 : state.fx().emitters());
        String render = "Render: " + ClientPortalRenderer.instance().debugLine() + " local=" + localMeshes.pending();
        String stencil = PortalViewRenderer.instance().debugLine() + " residentMiB=" + (seamlessTravel.residents().bytes() >> 20);
        List<String> sections = new ArrayList<>(List.of(view, stream, render, stencil));
        sections.addAll(PortalFrameStats.instance().debugSections());
        return sections;
    }

    private void detach() {
        reflections.clear();
        meshViews.detach();
        tick.detach();
        attachedLevel = null;
        attachedSurface = null;
    }

    private void freshSession() {
        outbound.clear();
        localMeshes.clear();
        ClientViewSession next = new ClientViewSession(config, new ClientPalette(BuiltInRegistries.BLOCK), dataVersion, brandTag);
        next.link(WormholesClient::uncompressedLink);
        ClientViewReceiver nextReceiver = new ClientViewReceiver(next);
        nextReceiver.travel(seamlessTravel::deliver);
        nextReceiver.arrivals(arrivals::deliver);
        nextReceiver.arrivalReset(arrivals::reset);
        nextReceiver.negotiationReset(() -> {
            outbound.clear();
            arrivals.clear();
        });
        ClientViewTick nextTick = new ClientViewTick(next, nextReceiver, config, stats);
        nextTick.sender(this::send);
        session = next;
        receiver = nextReceiver;
        tick = nextTick;
        stats.reset();
    }

    private static boolean uncompressedLink() {
        Minecraft minecraft = Minecraft.getInstance();
        ClientPacketListener listener = minecraft == null ? null : minecraft.getConnection();
        return listener != null && MinecraftConnections.uncompressed(listener.getConnection());
    }

    void send(ViewStreamMessage message) {
        outbound.send(message);
    }

    private void sendNow(ViewStreamMessage message) {
        try {
            sender.accept(MinecraftClientViewExtensions.CODEC.encodeC2S(message));
        } catch (ViewStreamProtocolException failure) {
            LOGGER.warn("Wormholes ClientView could not encode {}", MinecraftClientViewExtensions.CODEC.name(message), failure);
        }
    }

    private void reapplyChunk(LevelChunk chunk) {
        int chunkX = chunk.getPos().x();
        int chunkZ = chunk.getPos().z();
        ProjectionOverlay overlay = ProjectionOverlay.forLevel(chunk.getLevel());
        if (overlay != null) {
            overlay.reapply(chunkX, chunkZ, new ChunkSectionWriter(chunk, attachedSurface));
        }
        if (chunk.getLevel() == attachedLevel) {
            tick.chunkReloaded(chunkX, chunkZ);
        }
    }

    private void rebuildBlockEntities(LevelChunk chunk) {
        ProjectionOverlay overlay = ProjectionOverlay.forLevel(chunk.getLevel());
        if (overlay != null) {
            overlay.reapplyBlockEntities(chunk.getPos().x(), chunk.getPos().z(), new ChunkSectionWriter(chunk, attachedSurface));
        }
    }

    private void registerDebugEntry(Minecraft minecraft) {
        if (debugRegistered) {
            return;
        }
        debugRegistered = true;
        try {
            ClientViewDebugEntry.bind(this::debugSummary, this::debugDetail);
            minecraft.debugEntries.setStatus(ClientViewDebugEntry.STATUS_ID, DebugScreenEntryStatus.IN_OVERLAY);
            if (config.showDebugOverlay && !debugEnabled) {
                debugEnabled = true;
                minecraft.debugEntries.setStatus(ClientViewDebugEntry.DETAIL_ID, DebugScreenEntryStatus.IN_OVERLAY);
            }
        } catch (RuntimeException failure) {
            LOGGER.warn("Wormholes ClientView debug entry unavailable", failure);
        }
    }

    private static final class ChunkSectionWriter implements ProjectionOverlay.ChunkSections {
        private final LevelChunk chunk;
        private final ClientLevelSurface surface;

        private ChunkSectionWriter(LevelChunk chunk, ClientLevelSurface surface) {
            this.chunk = chunk;
            this.surface = surface;
        }

        @Override
        public BlockState state(int x, int y, int z) {
            int sectionIndex = chunk.getSectionIndex(y);
            if (sectionIndex < 0 || sectionIndex >= chunk.getSectionsCount()) {
                return null;
            }
            return chunk.getSection(sectionIndex).getBlockState(x & 15, y & 15, z & 15);
        }

        @Override
        public void write(int x, int y, int z, BlockState state) {
            int sectionIndex = chunk.getSectionIndex(y);
            if (sectionIndex < 0 || sectionIndex >= chunk.getSectionsCount()) {
                return;
            }
            LevelChunkSection section = chunk.getSection(sectionIndex);
            section.setBlockState(x & 15, y & 15, z & 15, state, false);
            for (Map.Entry<Heightmap.Types, Heightmap> heightmap : chunk.getHeightmaps()) {
                heightmap.getValue().update(x & 15, y, z & 15, state);
            }
        }

        @Override
        public void blockEntity(int x, int y, int z, BlockEntitySample sample) {
            if (surface != null) {
                surface.rebuildBlockEntity(chunk, x, y, z, sample);
            }
        }
    }
}
