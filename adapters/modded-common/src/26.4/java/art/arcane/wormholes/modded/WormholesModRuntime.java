package art.arcane.wormholes.modded;

import art.arcane.wormholes.modded.gravity.PortalGravity;
import art.arcane.optics.plate.ChunkLeaseRegistry;
import art.arcane.wormholes.menu.MenuController;
import art.arcane.wormholes.menu.MenuRegistry;
import art.arcane.wormholes.menu.MenuService;
import art.arcane.wormholes.menu.access.AccessMenuController;
import art.arcane.wormholes.menu.atlas.AtlasMenuController;
import art.arcane.wormholes.menu.cosmetics.CosmeticsMenuController;
import art.arcane.wormholes.menu.cost.CostMenuController;
import art.arcane.wormholes.menu.destination.DestinationMenuController;
import art.arcane.wormholes.menu.door.DoorAccessMenuController;
import art.arcane.wormholes.menu.extensions.ExtensionsMenuController;
import art.arcane.wormholes.menu.fidelity.FidelityMenuController;
import art.arcane.wormholes.menu.language.LanguageMenuController;
import art.arcane.wormholes.menu.nexus.DialMenuController;
import art.arcane.wormholes.menu.nexus.NetworkMenuController;
import art.arcane.wormholes.menu.portal.PortalMenuController;
import art.arcane.wormholes.menu.rtp.RtpMenuController;
import art.arcane.wormholes.menu.rules.RulesMenuController;
import art.arcane.wormholes.menu.settings.SettingsMenuController;
import art.arcane.wormholes.menu.transit.TransitMenuController;
import art.arcane.wormholes.modded.clientview.MinecraftClientViewCommands;
import art.arcane.wormholes.modded.clientview.MinecraftClientViewService;
import art.arcane.wormholes.modded.menu.MinecraftChestRenderer;
import art.arcane.wormholes.modded.menu.MinecraftMenuCaptures;
import art.arcane.wormholes.modded.menu.MinecraftMenuHost;
import art.arcane.wormholes.modded.menu.MinecraftMenuIcons;
import art.arcane.wormholes.modded.menu.MinecraftMenuTransport;
import art.arcane.wormholes.modded.menu.host.MinecraftAccessMenuHost;
import art.arcane.wormholes.modded.menu.host.MinecraftAtlasMenuHost;
import art.arcane.wormholes.modded.menu.host.MinecraftCosmeticsMenuHost;
import art.arcane.wormholes.modded.menu.host.MinecraftCostMenuHost;
import art.arcane.wormholes.modded.menu.host.MinecraftDestinationMenuHost;
import art.arcane.wormholes.modded.menu.host.MinecraftDialMenuHost;
import art.arcane.wormholes.modded.menu.host.MinecraftDoorAccessMenuHost;
import art.arcane.wormholes.modded.menu.host.MinecraftExtensionsMenuHost;
import art.arcane.wormholes.modded.menu.host.MinecraftFidelityMenuHost;
import art.arcane.wormholes.modded.menu.host.MinecraftGatewayMenuHost;
import art.arcane.wormholes.modded.menu.host.MinecraftNetworkMenuHost;
import art.arcane.wormholes.modded.menu.host.MinecraftPortalMenuHost;
import art.arcane.wormholes.modded.menu.host.MinecraftRtpMenuHost;
import art.arcane.wormholes.modded.menu.host.MinecraftRulesMenuHost;
import art.arcane.wormholes.modded.menu.host.MinecraftTransitMenuHost;
import art.arcane.wormholes.modded.seamless.RemoteRoutes;
import art.arcane.wormholes.modded.seamless.SeamlessMove;
import art.arcane.wormholes.portal.rtp.MinecraftRtpRuntime;
import art.arcane.wormholes.render.FidelitySettings;
import art.arcane.wormholes.chunk.presend.ChunkPreSendService;
import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.world.phys.Vec3;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.Random;
import java.util.concurrent.CancellationException;

public final class WormholesModRuntime {
    private static final Logger LOGGER = LoggerFactory.getLogger("Wormholes");
    private static final Map<MinecraftServer, WormholesModRuntime> ACTIVE = new ConcurrentHashMap<>();

    private final PriorityQueue<PendingTask> pending = new PriorityQueue<>(
        Comparator.comparingLong(PendingTask::dueTick).thenComparingLong(PendingTask::sequence));
    private final MinecraftNexus nexus = new MinecraftNexus(this);
    private final MinecraftPortalEffects effects = new MinecraftPortalEffects(this);
    private final MinecraftOperations operations = new MinecraftOperations(this);
    private final MinecraftRules rules = new MinecraftRules(this);
    private final MinecraftPortalConstruction construction = new MinecraftPortalConstruction(this);
    private final MinecraftPortalTools tools = new MinecraftPortalTools(this);
    private final MinecraftAtlasService atlas = new MinecraftAtlasService(this);
    private final MinecraftDoorService doors = new MinecraftDoorService(this);
    private final MinecraftNetworkService network = new MinecraftNetworkService(this);
    private final MinecraftProjectionService projections = new MinecraftProjectionService(this);
    private final MinecraftClientViewService clientViews = new MinecraftClientViewService(this);
    private final MinecraftChatInput chatInput = new MinecraftChatInput(this);
    private final MinecraftPortalMenuHost portalMenuHost = new MinecraftPortalMenuHost(this);
    private final MinecraftMenuCaptures menuCaptures = new MinecraftMenuCaptures(this);
    private final MinecraftChestRenderer chestRenderer = new MinecraftChestRenderer(this, new MinecraftMenuIcons(LOGGER::warn, portalMenuHost::template), menuCaptures);
    private final MinecraftMenuTransport menuTransport = new MinecraftMenuTransport(this);
    private final MinecraftPortalLookLabels lookLabels = new MinecraftPortalLookLabels(this);
    private final MinecraftLocalization localization = new MinecraftLocalization(this);
    private final MinecraftRtpRuntime rtp = new MinecraftRtpRuntime(this);
    private final MinecraftAccessService access = new MinecraftAccessService(this);
    private final MinecraftTravelCosts costs = new MinecraftTravelCosts(this);
    private final MinecraftNetworkTools networkTools = new MinecraftNetworkTools(this);
    private final MinecraftRecipeBook recipeBook = new MinecraftRecipeBook(this);
    private final RemoteRoutes remoteRoutes = new RemoteRoutes(this);
    private final Set<UUID> seamlessMoving = new HashSet<>();
    private volatile SeamlessMove.Events seamlessEvents = SeamlessMove.Events.NONE;
    private MinecraftServer server;
    private ChunkLeaseRegistry<ServerLevel> leases;
    private MinecraftChunkLeasePlatform leasePlatform;
    private ChunkPreSendService<ServerLevel, ServerPlayer> preSend;
    private WormholesModConfiguration configuration;
    private MinecraftStorePaths stores;
    private MinecraftPortalRegistry portals;
    private MenuService menus;
    private final MinecraftWormholesApi api = new MinecraftWormholesApi(this);
    private long tick;
    private long sequence;
    private boolean running;
    private Set<UUID> committingTeleports = Set.of();

    public synchronized void start(MinecraftServer server) {
        if (running) {
            throw new IllegalStateException("Wormholes is already running");
        }
        this.server = Objects.requireNonNull(server, "server");
        requireServerThread();
        PortalGravity.listen();
        try {
            configuration = new WormholesModConfiguration(MinecraftStorePaths.configDirectory(server.getServerDirectory()),
                new WormholesModConfiguration.Execution(server::execute, this::requireServerThread));
            stores = MinecraftStorePaths.of(server, configuration.settings().getMain().sharedSingleplayerStore);
            FidelitySettings.refresh(configuration.settings());
            tick = 0;
            sequence = 0;
            leasePlatform = new MinecraftChunkLeasePlatform(this);
            leases = new ChunkLeaseRegistry<>(leasePlatform, projections.scheduler(),
                new ChunkLeaseRegistry.Options(1000L, 50L, 3));
            preSend = new ChunkPreSendService<>(new MinecraftChunkPreSendPlatform(this), configuration::preSendOptions);
            portals = new MinecraftPortalRegistry(this, new MinecraftPortalRegistry.Options(
                stores.data().resolve("portals"), new PortalAccess()));
            menus = menuService();
            try {
                portals.load();
                doors.load(new MinecraftDoorService.Options(stores.doors(), new PortalAccess()));
                localization.start(stores.config(), configuration.settings());
            } catch (IOException error) {
                throw new UncheckedIOException("Could not load Wormholes portal data", error);
            }
            localization.startUpstreamCheck();
            nexus.start();
            construction.load();
            construction.vanilla().applyEndTravel();
            rules.start();
            costs.start();
            rtp.start();
            chatInput.start();
            atlas.start();
            network.start();
            networkTools.start();
            projections.start();
            clientViews.start();
            recipeBook.open(server);
            running = true;
            api.start();
            ACTIVE.put(server, this);
        } catch (RuntimeException error) {
            try {
                releaseServices();
            } catch (RuntimeException cleanupError) {
                error.addSuppressed(cleanupError);
            }
            clearRuntime();
            throw error;
        }
        LOGGER.info("Wormholes runtime started");
    }

    public static WormholesModRuntime forServer(MinecraftServer server) {
        return ACTIVE.get(server);
    }

    public TeleportScope beginTeleport(Entity entity) {
        requireServerThread();
        Set<UUID> previous = committingTeleports;
        Set<UUID> current = new HashSet<>(previous);
        List<Entity> participants = new ArrayList<>();
        participants.add(entity);
        for (int index = 0; index < participants.size(); index++) {
            Entity participant = participants.get(index);
            current.add(participant.getUUID());
            participants.addAll(participant.getPassengers());
        }
        committingTeleports = current;
        return new TeleportScope(this, previous);
    }

    public void authoritativeTeleport(ServerPlayer player, ServerLevel previousLevel, Vec3 previousPosition) {
        requireServerThread();
        if (committingTeleports.contains(player.getUUID())
            || player.level() == previousLevel && player.position().equals(previousPosition)) {
            return;
        }
        clientViews().cancelTravel(player);
        travelArrived(player);
        doors().cancelDeparture(player);
    }

    public RemoteRoutes remoteRoutes() {
        requireServerThread();
        return remoteRoutes;
    }

    public boolean seamlessMoving(ServerPlayer player) {
        return !seamlessMoving.isEmpty() && seamlessMoving.contains(player.getUUID());
    }

    public void seamlessMoving(ServerPlayer player, boolean moving) {
        requireServerThread();
        if (moving) {
            seamlessMoving.add(player.getUUID());
        } else {
            seamlessMoving.remove(player.getUUID());
        }
    }

    public SeamlessMove.Events seamlessEvents() {
        return seamlessEvents;
    }

    public void seamlessEvents(SeamlessMove.Events events) {
        seamlessEvents = Objects.requireNonNull(events, "events");
    }

    public void travelArrived(Entity entity) {
        requireServerThread();
        portals().recordTeleport(entity);
        doors().recordTeleport(entity);
    }

    public void tick() {
        synchronized (this) {
            if (!running) {
                return;
            }
            requireServerThread();
            tick++;
        }
        leasePlatform.tick();
        nexus.tick();
        recipeBook.tick();
        rules.tick();
        construction.tick();
        costs.tick();
        rtp.tick();
        effects.tick();
        tools.tick();
        portals.tick();
        doors.tick();
        atlas.tick();
        portalMenuHost.tick();
        menus.tick();
        lookLabels.tick();
        network.tick();
        projections.tick();
        operations.tick();
        api.tick();
        while (true) {
            PendingTask task;
            synchronized (this) {
                if (!running || pending.isEmpty() || pending.peek().dueTick() > tick) {
                    return;
                }
                task = pending.remove();
            }
            try {
                task.command().run();
            } catch (RuntimeException error) {
                LOGGER.error("Wormholes scheduled operation failed", error);
            }
        }
    }

    public synchronized void stop() {
        if (!running) {
            return;
        }
        requireServerThread();
        try {
            releaseServices();
        } catch (RuntimeException error) {
            LOGGER.error("Wormholes shutdown failed", error);
        } finally {
            clearRuntime();
        }
        LOGGER.info("Wormholes runtime stopped");
    }

    public void registerCommands(CommandDispatcher<CommandSourceStack> dispatcher) {
        CommandDispatcher<CommandSourceStack> declared = new CommandDispatcher<>();
        declared.register(Commands.literal("wormholes")
            .requires(MinecraftCommandTree.gate(source -> running()))
            .then(Commands.literal("status").executes(context -> {
                context.getSource().sendSuccess(() -> Component.literal(
                    "Wormholes runtime: " + (running() ? "running" : "stopped")), false);
                return running() ? 1 : 0;
            }))
            .then(Commands.literal("reload")
                .requires(MinecraftCommandTree.gate(source -> access.permission(source, "wormholes.admin")))
                .executes(context -> reloadCommand(context.getSource()))));
        operations.registerCommands(declared);
        tools.registerCommands(declared);
        atlas.registerCommands(declared);
        doors.registerCommands(declared);
        localization.registerCommands(declared);
        networkTools.registerCommands(declared);
        access.registerCommands(declared);
        new MinecraftRulesCommands(this).register(declared);
        new MinecraftNexusCommands(this).register(declared);
        new MinecraftClientViewCommands(this).register(declared);
        declared.register(Commands.literal("wh").requires(MinecraftCommandTree.gate(source -> running())).redirect(declared.getRoot().getChild("wormholes")));
        declared.register(Commands.literal("wormhole").requires(MinecraftCommandTree.gate(source -> running())).redirect(declared.getRoot().getChild("wormholes")));
        MinecraftCommandTree.install(declared, dispatcher);
    }

    public boolean attackBlock(ServerPlayer player, BlockPos position) {
        requireServerThread();
        if (tools.holding(player)) {
            return true;
        }
        boolean handled = construction.attackBlock(player, position)
            || MinecraftPortalInteractions.wand(this, player, InteractionHand.MAIN_HAND) || tools.attackBlock(player, position);
        if (handled) {
            tools.suppressSwing(player);
        }
        return handled;
    }

    public boolean useBlock(ServerPlayer player, InteractionHand hand, BlockHitResult hit) {
        requireServerThread();
        if (tools.holding(player)) {
            return true;
        }
        boolean handled = construction.useBlock(player, hand, hit) || MinecraftPortalInteractions.wand(this, player, hand)
            || MinecraftPortalInteractions.frame(this, player, hand, hit.getBlockPos()) || tools.useBlock(player, hand, hit)
            || doors.useBlock(player, hand, hit) || nexus.useBlock(player, hand, hit);
        if (handled) {
            tools.suppressSwing(player);
        }
        return handled;
    }

    public boolean useItem(ServerPlayer player, InteractionHand hand) {
        requireServerThread();
        if (tools.holding(player)) {
            return true;
        }
        boolean handled = MinecraftPortalInteractions.wand(this, player, hand) || doors.useItem(player, hand);
        if (handled) {
            tools.suppressSwing(player);
        }
        return handled;
    }

    public boolean attackAir(ServerPlayer player) {
        requireServerThread();
        if (tools.holding(player)) {
            return true;
        }
        return tools.attackAir(player);
    }

    public boolean beforeBreak(ServerPlayer player, BlockPos position) {
        requireServerThread();
        return construction.beforeBreak(player, position) || doors.beforeBreak(player, position);
    }

    public MinecraftWormholesApi api() {
        return api;
    }

    public MinecraftNexus nexus() {
        requireServerThread();
        return nexus;
    }

    public MinecraftRules rules() {
        requireServerThread();
        return rules;
    }

    public MinecraftPortalConstruction construction() {
        requireServerThread();
        return construction;
    }

    public MinecraftRecipeBook recipeBook() {
        return recipeBook;
    }

    public MinecraftDoorService doors() {
        requireServerThread();
        return doors;
    }

    public void playerJoined(ServerPlayer player) {
        if (running()) {
            menus().quit(player.getUUID());
        }
    }

    public void playerDisconnected(ServerPlayer player) {
        MinecraftServer current;
        synchronized (this) {
            current = server;
        }
        if (current != null && !current.isSameThread()) {
            current.execute(() -> releasePlayer(player));
            return;
        }
        releasePlayer(player);
    }

    public MinecraftRtpRuntime rtp() {
        requireServerThread();
        return rtp;
    }

    public MinecraftAccessService access() {
        requireServerThread();
        return access;
    }

    MinecraftOperations operations() {
        return operations;
    }

    public MinecraftPortalEffects effects() {
        return effects;
    }

    public MinecraftTravelCosts costs() {
        requireServerThread();
        return costs;
    }

    public MinecraftNetworkService network() {
        requireServerThread();
        return network;
    }

    public MinecraftNetworkTools networkTools() {
        requireServerThread();
        return networkTools;
    }

    public MinecraftLocalization localization() {
        requireServerThread();
        return localization;
    }

    public MinecraftProjectionService projections() {
        requireServerThread();
        return projections;
    }

    public MinecraftClientViewService clientViews() {
        return clientViews;
    }

    public MinecraftChatInput chatInput() {
        requireServerThread();
        return chatInput;
    }

    public MinecraftPortalMenuHost portalMenuHost() {
        return portalMenuHost;
    }

    public MinecraftMenuCaptures menuCaptures() {
        return menuCaptures;
    }

    public MenuService menus() {
        requireServerThread();
        return Objects.requireNonNull(menus, "Wormholes is not running");
    }

    public MinecraftMenuTransport menuTransport() {
        return menuTransport;
    }

    public MinecraftAtlasService atlas() {
        requireServerThread();
        return atlas;
    }

    public MinecraftPortalTools tools() {
        return tools;
    }

    public MinecraftPortalRegistry portals() {
        requireServerThread();
        return Objects.requireNonNull(portals, "Wormholes is not running");
    }

    public synchronized boolean schedule(Runnable command, long delayTicks) {
        Objects.requireNonNull(command, "command");
        if (!running) {
            return false;
        }
        pending.add(new PendingTask(Math.addExact(tick, Math.max(1L, delayTicks)), sequence++, command));
        return true;
    }

    public synchronized boolean running() {
        return running;
    }

    public synchronized MinecraftServer server() {
        return Objects.requireNonNull(server, "Wormholes is not running");
    }

    public ChunkLeaseRegistry<ServerLevel> leases() {
        requireServerThread();
        return Objects.requireNonNull(leases, "Wormholes is not running");
    }

    public ChunkPreSendService<ServerLevel, ServerPlayer> preSend() {
        requireServerThread();
        return Objects.requireNonNull(preSend, "Wormholes is not running");
    }

    public WormholesModConfiguration configuration() {
        requireServerThread();
        return Objects.requireNonNull(configuration, "Wormholes is not running");
    }

    public MinecraftStorePaths stores() {
        requireServerThread();
        return Objects.requireNonNull(stores, "Wormholes is not running");
    }

    public void requireServerThread() {
        if (!server().isSameThread()) {
            throw new IllegalStateException("Wormholes world operations require the server thread");
        }
    }

    private void releasePlayer(ServerPlayer player) {
        if (!running()) {
            return;
        }
        MinecraftClientProfiles.forget(player);
        requireServerThread();
        rules.disconnected(player);
        rtp.disconnected(player);
        costs.disconnected(player);
        network.handoffs().disconnected(player);
        chatInput.disconnected(player);
        if (!superseded(player)) {
            portalMenuHost.playerDisconnected(player);
            menuCaptures.disconnected(player);
            chestRenderer.disconnected(player.getUUID());
            menus.quit(player.getUUID());
        }
        lookLabels.playerDisconnected(player);
        projections.playerDisconnected(player);
        tools.playerDisconnected(player);
        doors.playerDisconnected(player);
        atlas.playerDisconnected(player);
        portals.playerDisconnected(player);
        remoteRoutes.forget(player.getUUID(), false);
        seamlessMoving.remove(player.getUUID());
    }

    private boolean superseded(ServerPlayer player) {
        ServerPlayer current = server().getPlayerList().getPlayer(player.getUUID());
        return current != null && current != player;
    }

    private MenuService menuService() {
        MinecraftMenuHost host = new MinecraftMenuHost(this, new MinecraftMenuHost.Options(chestRenderer, menuCaptures));
        MinecraftExtensionsMenuHost extensions = new MinecraftExtensionsMenuHost(MinecraftExtensionEntries.create(this));
        List<MenuController> controllers = new ArrayList<>(16);
        controllers.add(new PortalMenuController(portalMenuHost, new MinecraftGatewayMenuHost(this)));
        controllers.add(new SettingsMenuController(portalMenuHost, extensions));
        controllers.add(new CosmeticsMenuController(portalMenuHost, new MinecraftCosmeticsMenuHost()));
        controllers.add(new CostMenuController(portalMenuHost, new MinecraftCostMenuHost(this)));
        controllers.add(new DestinationMenuController(portalMenuHost, new MinecraftDestinationMenuHost(this)));
        controllers.add(new ExtensionsMenuController(portalMenuHost, extensions));
        controllers.add(new RtpMenuController(portalMenuHost, new MinecraftRtpMenuHost(this)));
        controllers.add(new TransitMenuController(portalMenuHost, new MinecraftTransitMenuHost(this)));
        controllers.add(new FidelityMenuController(portalMenuHost, new MinecraftFidelityMenuHost(this)));
        controllers.add(new RulesMenuController(portalMenuHost, new MinecraftRulesMenuHost(this)));
        controllers.add(new LanguageMenuController(localization.languageMenus()));
        controllers.add(new NetworkMenuController(new MinecraftNetworkMenuHost(this), new Random()));
        controllers.add(new DialMenuController(new MinecraftDialMenuHost(this)));
        controllers.add(new AtlasMenuController(new MinecraftAtlasMenuHost(this)));
        controllers.add(new AccessMenuController(new MinecraftAccessMenuHost(this)));
        controllers.add(new DoorAccessMenuController(new MinecraftDoorAccessMenuHost(this)));
        return new MenuService(host, new MenuRegistry(controllers));
    }

    private void releaseServices() {
        RuntimeException failure = null;
        for (Runnable cleanup : new Runnable[] {
            recipeBook::close,
            operations::close,
            effects::close,
            nexus::close,
            rules::close,
            construction::close,
            MinecraftWindow::closeAll,
            portalMenuHost::close,
            menuCaptures::close,
            chestRenderer::close,
            () -> { if (menus != null) { menus.shutdown(); } },
            lookLabels::close,
            chatInput::close,
            clientViews::close,
            remoteRoutes::close,
            projections::close,
            networkTools::close,
            rtp::close,
            costs::close,
            api::close,
            network::close,
            doors::close,
            atlas::close,
            tools::close,
            localization::close,
            access::close,
            () -> { if (portals != null) { portals.close(); } },
            () -> { if (configuration != null) { configuration.close(); } },
            () -> { if (leases != null) { leases.shutdown(); } },
            () -> { if (leasePlatform != null) { leasePlatform.close(); } }
        }) {
            try {
                cleanup.run();
            } catch (RuntimeException error) {
                if (failure == null) {
                    failure = error;
                } else {
                    failure.addSuppressed(error);
                }
            }
        }
        if (failure != null) {
            throw failure;
        }
    }

    private void clearRuntime() {
        if (server != null) {
            ACTIVE.remove(server, this);
        }
        committingTeleports = Set.of();
        seamlessMoving.clear();
        running = false;
        pending.clear();
        portals = null;
        menus = null;
        configuration = null;
        stores = null;
        preSend = null;
        leases = null;
        leasePlatform = null;
        server = null;
    }

    private int reloadCommand(CommandSourceStack source) {
        source.sendSuccess(() -> Component.literal("Wormholes configuration reload started."), false);
        configuration().reload().whenComplete((settings, error) -> {
            if (error instanceof CancellationException) {
                return;
            }
            if (error != null) {
                LOGGER.error("Wormholes configuration reload failed; retaining current settings", error);
                source.sendFailure(Component.literal("Wormholes configuration reload failed; current settings retained."));
                return;
            }
            FidelitySettings.refresh(settings);
            MinecraftClientProfiles.clear();
            recipeBook.refresh();
            construction.vanilla().applyEndTravel();
            try {
                network.reload();
            } catch (RuntimeException reloadError) {
                LOGGER.error("Wormholes networking reload failed", reloadError);
                source.sendFailure(Component.literal("Configuration loaded, but networking reload failed."));
                return;
            }
            localization.reload(settings).whenComplete((ignored, languageError) -> {
                if (languageError != null) {
                    LOGGER.error("Wormholes language reload failed", languageError);
                    source.sendFailure(Component.literal("Configuration loaded, but language reload failed."));
                } else {
                    source.sendSuccess(() -> Component.literal("Wormholes configuration reloaded."), true);
                }
            });
        });
        return 1;
    }

    private final class PortalAccess implements MinecraftPortalRegistry.Access, MinecraftDoorService.Access {
        @Override
        public boolean administrator(ServerPlayer player) {
            return access.administrator(player);
        }

        @Override
        public boolean permission(ServerPlayer player, String node) {
            return access.permission(player, node);
        }

        @Override
        public boolean nameAlias() {
            return configuration.settings().getAccess().legacyNameNodeEnabled;
        }
    }

    private record PendingTask(long dueTick, long sequence, Runnable command) {
    }
    public static final class TeleportScope implements AutoCloseable {
        private final WormholesModRuntime runtime;
        private final Set<UUID> previous;
        private boolean closed;

        private TeleportScope(WormholesModRuntime runtime, Set<UUID> previous) {
            this.runtime = runtime;
            this.previous = previous;
        }

        @Override
        public void close() {
            runtime.requireServerThread();
            if (!closed) {
                closed = true;
                runtime.committingTeleports = previous;
            }
        }
    }

}
