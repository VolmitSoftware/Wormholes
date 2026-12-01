package art.arcane.wormholes;

import art.arcane.optics.view.WorldChangeTracker;
import art.arcane.volmlib.integration.ReloadAware;
import art.arcane.volmlib.integration.ReloadPreparation;
import art.arcane.volmlib.integration.VaultEconomy;
import art.arcane.volmlib.util.diagnostics.BukkitDebugDump;
import art.arcane.volmlib.util.director.help.DirectorMiniMenu;
import art.arcane.volmlib.util.director.theme.DirectorProduct;
import art.arcane.volmlib.util.director.theme.DirectorThemes;
import art.arcane.volmlib.util.localization.BukkitLanguageSwitcher;
import art.arcane.volmlib.util.localization.LocalizationSnapshot;
import art.arcane.volmlib.util.localization.PluginLanguageEditor;
import art.arcane.volmlib.util.localization.PluginLanguageService;
import art.arcane.volmlib.util.localization.VolmitLocales;
import art.arcane.volmlib.util.plugin.ComponentText;
import art.arcane.volmlib.util.scheduling.FoliaScheduler;
import art.arcane.volmlib.util.scheduling.SchedulerBridge;
import art.arcane.volmlib.util.scheduling.SchedulerRuntime;
import art.arcane.volmlib.util.update.BukkitUpdateService;
import art.arcane.wormholes.access.adapters.ReflectiveEnvironment;
import art.arcane.wormholes.access.adapters.WorldGuardFlags;
import art.arcane.wormholes.api.portal.NetherPortalShapes;
import art.arcane.wormholes.api.traversal.internal.TraversalCostGateway;
import art.arcane.wormholes.api.traversal.internal.TraversalCostPolicy;
import art.arcane.wormholes.chunk.BukkitChunkLeaseProvider;
import art.arcane.wormholes.chunk.ChunkSendRateTuner;
import art.arcane.wormholes.chunk.presend.BukkitChunkPreSendProvider;
import art.arcane.wormholes.config.WormholesSettings;
import art.arcane.wormholes.integration.fawe.FaweProjectionIntegration;
import art.arcane.wormholes.localization.WormholesLanguages;
import art.arcane.wormholes.localization.WormholesLocalization;
import art.arcane.wormholes.menu.BukkitMenuHost;
import art.arcane.wormholes.network.PortalSyncService;
import art.arcane.wormholes.network.TraversalService;
import art.arcane.wormholes.network.replication.capture.CaptureRuntime;
import art.arcane.wormholes.network.view.ViewServer;
import art.arcane.wormholes.papi.WormholesPlaceholders;
import art.arcane.wormholes.platform.BukkitOpticsScheduler;
import art.arcane.wormholes.platform.BukkitRegionTaskProvider;
import art.arcane.wormholes.portal.ArrivalWarmer;
import art.arcane.wormholes.portal.ILocalPortal;
import art.arcane.wormholes.portal.rtp.BukkitRtpEnvironment;
import art.arcane.wormholes.portal.rtp.BukkitRtpRuntime;
import art.arcane.wormholes.portal.vanilla.VanillaPortalReplacer;
import art.arcane.wormholes.render.CitizensLocalEntityOcclusionListener;
import art.arcane.wormholes.service.PacketEventsRuntime;
import art.arcane.wormholes.service.StatsSnapshotWriter;
import art.arcane.wormholes.service.WormholesCommandService;
import art.arcane.wormholes.service.WormholesHud;
import art.arcane.wormholes.service.WormholesIntegrationService;
import art.arcane.wormholes.util.J;
import art.arcane.wormholes.util.common.SplashScreen;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.plugin.ServicePriority;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.logging.Level;

/**
 * Startup, reload and shutdown of the Bukkit plugin. {@link Wormholes} forwards to this class so the packed jar
 * keeps only the plugin class and the types it names outside its compressed runtime.
 */
public final class WormholesLifecycle {
    private static final String PAPER_ASYNC_CHAT_EVENT_CLASS = "io.papermc.paper.event.player.AsyncChatEvent";
    private static final boolean PAPER_ASYNC_CHAT_AVAILABLE =
        isPaperAsyncChatAvailable(Wormholes.class.getClassLoader());
    private static final ConcurrentHashMap<UUID, Consumer<String>> CHAT_INPUTS = new ConcurrentHashMap<>();

    private final Wormholes plugin;
    private final AtomicBoolean alreadyDrained = new AtomicBoolean(false);
    private final WormholesDoorLifecycle doors;
    private final WormholesNetworkRuntime network;
    private final WormholesDiagnosticsRuntime diagnostics;
    private final WormholesReloadCoordinator reloads;
    private WormholesLanguages languages;
    private PluginLanguageService languageService;
    private PluginLanguageEditor languageEditor;
    private BukkitLanguageSwitcher languageSwitcher;
    private BukkitUpdateService updateService;
    private BukkitDebugDump debugDump;
    private SchedulerRuntime schedulerRuntime;
    private PacketEventsRuntime packetEventsRuntime;
    private WormholesCommandService commandService;
    private WormholesIntegrationService integrationService;
    private FaweProjectionIntegration faweProjectionIntegration;
    private BukkitMenuHost menuHost;

    WormholesLifecycle(Wormholes plugin) {
        this.plugin = plugin;
        doors = new WormholesDoorLifecycle(plugin);
        network = new WormholesNetworkRuntime(plugin);
        diagnostics = new WormholesDiagnosticsRuntime(plugin);
        reloads = new WormholesReloadCoordinator(plugin, doors, network, diagnostics);
    }

    void load() {
        WorldGuardFlags.registerAtLoad(ReflectiveEnvironment.bukkit());
        packetEvents().load();
    }

    void enable() {
        boolean success = true;
        String errorMessage = "";

        resetForEnable();
        doors.prepareSpigotPocketDatapack();
        preloadPersistenceClasses();

        try {
            WormholesSettings loadedSettings = WormholesSettings.loadAll(plugin.getDataFolder().toPath());
            byte[] appliedSettingsSnapshot = loadedSettings.canonicalSnapshot();
            Wormholes.settings = loadedSettings;
            Settings.refresh(Wormholes.settings);
            Wormholes.vaultEconomy = new VaultEconomy(plugin);
            languages = new WormholesLanguages(plugin.getDataFolder().toPath(), plugin.getLogger());
            languages.setSelfWriteListener(reloads::noteLanguageWrite);
            languages.setUpdateListener(this::languageUpdated);
            Wormholes.localization = new WormholesLocalization();
            reloads.reloadLocalization(Wormholes.settings);
            enableLanguageSwitcher();
            updateService = BukkitUpdateService.register(plugin,
                    new BukkitUpdateService.Options("VolmitSoftware", "Wormholes",
                            "wormholes.update", () -> Wormholes.settings.isUpdateNotifications()));
            debugDump = BukkitDebugDump.create(plugin, new BukkitDebugDump.Options(
                () -> true,
                () -> languages::diagnostics,
                new BukkitDebugDump.Presentation(
                    "/wormholes debug dump",
                    "/wormholes",
                    DirectorMiniMenu.Theme.fromDirectorTheme(DirectorThemes.forProduct(DirectorProduct.WORMHOLES)),
                    (key, arguments) -> ComponentText.literal(Wormholes.text().directorText(key, arguments))
                )
            ));
            this.schedulerRuntime = installSchedulerBridge();
            BukkitRegionTaskProvider.install(plugin);
            BukkitOpticsScheduler opticsScheduler = BukkitOpticsScheduler.install(plugin);
            BukkitChunkLeaseProvider.install(plugin, opticsScheduler);
            BukkitChunkPreSendProvider.install(plugin);
            ChunkSendRateTuner.install(plugin);

            packetEvents().init();
            WormholesHud.start(plugin);

            Wormholes.subsystems = new WormholesSubsystems(plugin.getLogger());
            Wormholes.subsystems.registerAll();

            Wormholes.blockManager = new BlockManager();
            Wormholes.effectManager = new EffectManager();
            Wormholes.constructionManager = new ConstructionManager();
            Wormholes.wandSelectionManager = new WandSelectionManager();
            Wormholes.portalManager = new PortalManager();
            Wormholes.traversableManager = new TraversableManager();
            Wormholes.projectionChangeTracker = new WorldChangeTracker();
            if (plugin.getServer().getPluginManager().isPluginEnabled("FastAsyncWorldEdit")) {
                try {
                    faweProjectionIntegration = FaweProjectionIntegration.enable(plugin, Wormholes.projectionChangeTracker);
                } catch (RuntimeException | LinkageError failure) {
                    plugin.getLogger().log(Level.WARNING, "FAWE projection tracking could not start; Wormholes remains available", failure);
                }
            }
            Wormholes.projectionManager = new ProjectionManager(packetEvents().projectionChunkTracker(), opticsScheduler);
            Wormholes.arrivalWarmer = new ArrivalWarmer();
            Wormholes.rtpRuntime = new BukkitRtpEnvironment(plugin, Wormholes.portalManager).createRuntime();
            Wormholes.projectionManager.setRtpProjectionProvider(Wormholes.rtpRuntime);
            doors.applySetting(Wormholes.settings);

            plugin.getServer().getPluginManager().registerEvents(Wormholes.blockManager, plugin);
            plugin.getServer().getPluginManager().registerEvents(Wormholes.effectManager, plugin);
            plugin.getServer().getPluginManager().registerEvents(Wormholes.constructionManager, plugin);
            plugin.getServer().getPluginManager().registerEvents(Wormholes.wandSelectionManager, plugin);
            plugin.getServer().getPluginManager().registerEvents(new PortalSkinListener(), plugin);
            plugin.getServer().getPluginManager().registerEvents(Wormholes.portalManager, plugin);
            plugin.getServer().getPluginManager().registerEvents(Wormholes.traversableManager, plugin);
            plugin.getServer().getPluginManager().registerEvents(Wormholes.projectionManager, plugin);
            Wormholes.projectionManager.registerTickHeadroom(plugin);
            Wormholes.projectionManager.registerClientView(plugin);
            if (plugin.getServer().getPluginManager().isPluginEnabled("Citizens")) {
                plugin.getServer().getPluginManager().registerEvents(
                    new CitizensLocalEntityOcclusionListener(Wormholes.projectionManager), plugin);
            }
            plugin.getServer().getPluginManager().registerEvents(new art.arcane.wormholes.render.ProjectionChangeListener(Wormholes.projectionChangeTracker), plugin);
            plugin.getServer().getPluginManager().registerEvents(new art.arcane.wormholes.service.WormholesHudListener(), plugin);
            VanillaPortalReplacer vanillaPortalReplacer = new VanillaPortalReplacer();
            plugin.getServer().getPluginManager().registerEvents(vanillaPortalReplacer, plugin);
            plugin.getServer().getServicesManager().register(NetherPortalShapes.class, vanillaPortalReplacer, plugin, ServicePriority.Normal);
            registerChatInputListener();
            menuHost = new BukkitMenuHost(plugin, Wormholes.portalManager, () -> Wormholes.settings.getMenus().nativeScreens);
            Wormholes.menus = menuHost.start();
            J.ar(() -> {
                BukkitRtpRuntime activeRuntime = Wormholes.rtpRuntime;
                if (activeRuntime != null) {
                    activeRuntime.sweepAttendance();
                }
            }, 20);

            network.bootstrap(Wormholes.settings);
            J.ar(() -> {
                ArrivalWarmer activeWarmer = Wormholes.arrivalWarmer;
                if (activeWarmer != null) {
                    activeWarmer.sweep();
                }
            }, 40);
            J.sr(vanillaPortalReplacer::validateDimensionalFrames, 40);

            commandService = new WormholesCommandService(plugin);
            commandService.register();

            integrationService = new WormholesIntegrationService();
            integrationService.register();

            registerPlaceholders();

            Wormholes.traversalCostGateway = TraversalCostGateway.bukkit(plugin, () -> TraversalCostPolicy.of(
                Settings.TRAVERSAL_API_ENABLED,
                Settings.TRAVERSAL_API_PROVIDER_FAILURE_POLICY,
                Settings.TRAVERSAL_API_PROVIDER_FAULT_LIMIT,
                Settings.TRAVERSAL_API_SLOW_PROVIDER_MILLIS));

            Wormholes.subsystems.startAll(plugin);

            diagnostics.start();
            network.startCaptureRuntime();
            reloads.startHotloadManager(appliedSettingsSnapshot);
            startLanguageSync();
        } catch (Exception ex) {
            success = false;
            errorMessage = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
            plugin.getLogger().log(Level.SEVERE, "Error enabling plugin", ex);
        }

        SplashScreen.print(plugin, success, errorMessage);

        if (!success) {
            abortFailedEnable();
        }
    }

    private void resetForEnable() {
        Wormholes.instance = plugin;
        Wormholes.INSTANCE = plugin;
        alreadyDrained.set(false);
        doors.clearDisablePending();
        unregisterIntegrationService();
        unregisterPlaceholders();
        try {
            HandlerList.unregisterAll(plugin);
        } catch (Throwable ex) {
            plugin.getLogger().log(Level.WARNING, "Error clearing stale listeners before enable", ex);
        }
    }

    private void abortFailedEnable() {
        try {
            tearDownBeforeDrain();
        } catch (Throwable ex) {
            plugin.getLogger().log(Level.SEVERE, "Error tearing down Wormholes after a failed enable", ex);
        }
        try {
            plugin.getServer().getPluginManager().disablePlugin(plugin);
        } catch (Throwable ex) {
            plugin.getLogger().log(Level.SEVERE, "Wormholes failed to enable and could not disable itself", ex);
        }
    }

    void disable() {
        if (updateService != null) {
            updateService.close();
            updateService = null;
        }
        if (debugDump != null) {
            debugDump.close();
            debugDump = null;
        }
        if (languageSwitcher != null) {
            languageSwitcher.close();
        }
        if (languageEditor != null) {
            languageEditor.close();
            languageEditor = null;
        }
        if (languageService != null) {
            languageService.close();
            languageService = null;
        }
        tearDownBeforeDrain();
        if (languages != null) {
            languages.close();
            languages = null;
        }
    }

    CompletionStage<ReloadPreparation> prepareReload() {
        FaweProjectionIntegration integration = faweProjectionIntegration;
        if (integration == null) {
            return CompletableFuture.completedFuture(ReloadPreparation.readyToUnload());
        }
        if (!integration.supportsReload()) {
            String refusalReason = "FAWE does not expose edit completion hooks; restart the server to unload Wormholes safely";
            plugin.getLogger().warning(refusalReason);
            return CompletableFuture.completedFuture(ReloadPreparation.refuse(refusalReason));
        }
        return integration.prepareReload(Duration.ofSeconds(90)).handle((ignored, failure) -> {
            if (failure == null) {
                return ReloadPreparation.readyToUnload();
            }
            plugin.getLogger().log(Level.WARNING, "Cannot confirm FAWE edit completion before unloading Wormholes", failure);
            return ReloadPreparation.refuse("FAWE edit completion could not be confirmed; Wormholes remains loaded");
        });
    }

    CompletionStage<Void> cancelReload() {
        FaweProjectionIntegration integration = faweProjectionIntegration;
        if (integration != null) {
            integration.cancelReload();
        }
        return CompletableFuture.completedFuture(null);
    }

    CompletionStage<Void> commitReload(ReloadAware.PreUnloadReason reason) {
        plugin.getLogger().info("BileTools reload commit started (" + reason + "). Tearing down Wormholes managers and PacketEvents.");
        tearDownBeforeDrain();
        return CompletableFuture.completedFuture(null);
    }

    private void tearDownBeforeDrain() {
        try {
            reloads.stopHotloadManagerDuringDrain();
        } catch (Throwable ex) {
            plugin.getLogger().log(Level.WARNING, "Error during HotloadManager stop", ex);
        }
        shutdownMenusBeforeManagers();
        shutdownSubsystemsBeforeManagers();
        unregisterIntegrationService();
        unregisterPlaceholders();
        shutdownPortalSyncBeforeRegionTasks();
        doors.shutdownManagerBeforeSchedulers();
        doors.shutdownPocketWorldService();
        shutdownRtpBeforeSchedulers();

        if (faweProjectionIntegration != null) {
            try {
                faweProjectionIntegration.close();
            } catch (Throwable ex) {
                plugin.getLogger().log(Level.WARNING, "Error closing FAWE projection integration", ex);
            }
            faweProjectionIntegration = null;
        }
        shutdownTraversalBeforeSchedulers();
        shutdownPortalManagerBeforeCostGateway();
        TraversalCostGateway gateway = Wormholes.traversalCostGateway;
        if (gateway != null) {
            gateway.shutdown();
            Wormholes.traversalCostGateway = null;
        }
        BukkitRegionTaskProvider.shutdown();
        BukkitOpticsScheduler.shutdown();
        shutdownProjectionBeforeSchedulers();
        shutdownViewServerBeforeSchedulers();
        shutdownArrivalWarmerBeforeSchedulers();
        shutdownChunkPreSendBeforeSchedulers();
        shutdownChunkLeasesBeforeSchedulers();
        shutdownEffectsBeforeSchedulers();
        if (schedulerRuntime != null) {
            schedulerRuntime.cancelPluginTasks();
        }
        FoliaScheduler.cancelTasks(plugin);
        drain();
    }

    private void shutdownMenusBeforeManagers() {
        BukkitMenuHost activeMenus = menuHost;
        menuHost = null;
        Wormholes.menus = null;
        if (activeMenus == null) {
            return;
        }
        try {
            activeMenus.stop();
        } catch (Throwable ex) {
            plugin.getLogger().log(Level.WARNING, "Error during menu teardown", ex);
        }
    }

    private void shutdownSubsystemsBeforeManagers() {
        WormholesSubsystems active = Wormholes.subsystems;
        if (active == null) {
            return;
        }
        try {
            active.stopAll();
        } catch (Throwable ex) {
            plugin.getLogger().log(Level.WARNING, "Error during subsystem teardown", ex);
        }
    }

    private void shutdownPortalSyncBeforeRegionTasks() {
        PortalSyncService<ILocalPortal> activePortalSync = Wormholes.portalSyncService;
        if (activePortalSync != null) {
            activePortalSync.shutdown();
        }
    }

    private void shutdownTraversalBeforeSchedulers() {
        TraversalService activeTraversal = Wormholes.traversalService;
        if (activeTraversal == null) {
            return;
        }
        try {
            activeTraversal.shutdown();
        } catch (Throwable ex) {
            plugin.getLogger().log(Level.WARNING, "Error during TraversalService pre-scheduler shutdown", ex);
        }
    }

    private void shutdownPortalManagerBeforeCostGateway() {
        PortalManager activePortalManager = Wormholes.portalManager;
        if (activePortalManager == null) {
            return;
        }
        try {
            activePortalManager.shutDown();
        } catch (Throwable ex) {
            plugin.getLogger().log(Level.WARNING, "Error during PortalManager pre-cost-gateway shutdown", ex);
        } finally {
            if (Wormholes.portalManager == activePortalManager) {
                Wormholes.portalManager = null;
            }
        }
    }

    private void shutdownRtpBeforeSchedulers() {
        BukkitRtpRuntime activeRuntime = Wormholes.rtpRuntime;
        Wormholes.rtpRuntime = null;
        if (activeRuntime == null) {
            return;
        }
        try {
            activeRuntime.close();
        } catch (Throwable ex) {
            plugin.getLogger().log(Level.WARNING, "Error during RTP runtime shutdown", ex);
        }
    }

    private void shutdownProjectionBeforeSchedulers() {
        ProjectionManager activeProjection = Wormholes.projectionManager;
        if (activeProjection != null) {
            activeProjection.setRtpProjectionProvider(null);
            activeProjection.shutdown();
        }
    }

    private void shutdownViewServerBeforeSchedulers() {
        ViewServer activeViewServer = Wormholes.viewServer;
        if (activeViewServer == null) {
            return;
        }
        try {
            activeViewServer.shutdown();
        } catch (Throwable ex) {
            plugin.getLogger().log(Level.WARNING, "Error during ViewServer pre-scheduler shutdown", ex);
        }
    }

    private void shutdownArrivalWarmerBeforeSchedulers() {
        ArrivalWarmer activeWarmer = Wormholes.arrivalWarmer;
        if (activeWarmer == null) {
            return;
        }
        try {
            activeWarmer.shutdown();
        } catch (Throwable ex) {
            plugin.getLogger().log(Level.WARNING, "Error during ArrivalWarmer pre-scheduler shutdown", ex);
        }
    }

    private void shutdownChunkLeasesBeforeSchedulers() {
        try {
            BukkitChunkLeaseProvider.shutdown();
        } catch (Throwable ex) {
            plugin.getLogger().log(Level.WARNING, "Error during chunk lease registry shutdown", ex);
        }
    }

    private void shutdownChunkPreSendBeforeSchedulers() {
        try {
            BukkitChunkPreSendProvider.shutdown();
        } catch (Throwable ex) {
            plugin.getLogger().log(Level.WARNING, "Error during chunk pre-send shutdown", ex);
        }
    }

    private void shutdownEffectsBeforeSchedulers() {
        EffectManager activeEffects = Wormholes.effectManager;
        if (activeEffects != null) {
            activeEffects.shutdown();
        }
    }

    private void preloadPersistenceClasses() {
        ClassLoader loader = plugin.getClass().getClassLoader();
        String[] names = {
            "art.arcane.volmlib.util.json.JSONString",
            "art.arcane.volmlib.util.json.JSONObject",
            "art.arcane.volmlib.util.json.JSONArray",
            "art.arcane.volmlib.util.json.JSONTokener",
            "art.arcane.volmlib.util.json.JSONException"
        };
        for (String name : names) {
            try {
                Class.forName(name, true, loader);
            } catch (Throwable ignored) {
            }
        }
        try {
            art.arcane.volmlib.util.json.JSONObject warm = new art.arcane.volmlib.util.json.JSONObject();
            warm.put("warmup", true);
            warm.put("list", new art.arcane.volmlib.util.json.JSONArray().put(1));
            warm.toString();
        } catch (Throwable ignored) {
        }
    }

    private void unregisterIntegrationService() {
        if (integrationService != null) {
            integrationService.unregister();
            integrationService = null;
        }
    }

    private void registerPlaceholders() {
        WormholesPlaceholders active = new WormholesPlaceholders(plugin.getDescription().getVersion(), plugin.getLogger());
        Wormholes.placeholders = active;
        active.install(plugin);
    }

    private void unregisterPlaceholders() {
        WormholesPlaceholders active = Wormholes.placeholders;
        Wormholes.placeholders = null;

        if (active == null) {
            return;
        }

        try {
            active.unregister();
        } catch (Throwable ex) {
            plugin.getLogger().log(Level.WARNING, "Error unregistering the PlaceholderAPI expansion", ex);
        }
    }

    Wormholes.ResetResult resetEverythingNow() throws IOException {
        return reloads.resetEverythingNow();
    }

    void reconfigureUpdates() {
        if (updateService != null) {
            updateService.reconfigure();
        }
    }

    public PluginLanguageService getLanguageService() {
        return languageService;
    }

    public WormholesLanguages getLanguages() {
        return languages;
    }

    public BukkitDebugDump debugDump() {
        return debugDump;
    }

    public BukkitLanguageSwitcher getLanguageSwitcher() {
        return languageSwitcher;
    }

    public PluginLanguageEditor getLanguageEditor() {
        return languageEditor;
    }

    void language(CommandSender sender, String[] arguments) {
        BukkitMenuHost activeMenus = menuHost;
        if (activeMenus != null && sender instanceof Player player && arguments.length >= 2 && arguments.length <= 3
            && arguments[0].equalsIgnoreCase("server") && arguments[1].equalsIgnoreCase("edit")
            && activeMenus.openLanguageEditor(player, arguments.length == 3 ? arguments[2] : null)) {
            return;
        }
        languageSwitcher.command(sender, arguments);
    }

    private void enableLanguageSwitcher() {
        languageService = new PluginLanguageService(new PluginLanguageService.Options(
                plugin.getDataFolder().toPath().resolve("languages/language-preferences.properties"),
                languages::availableLocales,
                () -> Wormholes.settings.getLanguage(),
                () -> Wormholes.localization.defaultSnapshot(),
                locale -> Wormholes.localization.loadSnapshot(languages, locale,
                        VolmitLocales.ENGLISH.equals(locale) ? "" : Wormholes.settings.getLanguageFallbacks()),
                this::selectLanguage,
                plugin.getLogger()));
        languages.attach(languageService);
        languageEditor = new PluginLanguageEditor(languageService,
                Wormholes.localization.editorOptions(languages, () -> Wormholes.settings.getLanguageFallbacks()));
        languageSwitcher = BukkitLanguageSwitcher.register(plugin, languageService,
                new BukkitLanguageSwitcher.Options("wormholes", "wormholes.admin",
                        DirectorMiniMenu.Theme.fromDirectorTheme(DirectorThemes.forProduct(DirectorProduct.WORMHOLES)),
                        Wormholes.localization.directorResolver(),
                        Wormholes.localization.editorOptions(languages, () -> Wormholes.settings.getLanguageFallbacks()),
                        null,
                        languages::checkAsync,
                        locale -> languages.metaName(locale).orElse(null)));
    }

    private void startLanguageSync() {
        languages.sourceFailure().ifPresent(failure -> plugin.getLogger().log(Level.WARNING,
                "Language source is unavailable; built-in English and installed language files remain active", failure));
        languages.checkAsync();
        String locale = Wormholes.settings.getLanguage();
        if (languages.isInstalled(locale) || !languages.isRepositoryLocale(locale)) {
            return;
        }
        languages.installAsync(locale).whenComplete((content, failure) -> {
            if (failure != null) {
                plugin.getLogger().log(Level.WARNING, "Unable to install language " + locale
                        + "; built-in English and installed language files remain active", failure);
                return;
            }
            if (!plugin.isEnabled() || !locale.equals(Wormholes.settings.getLanguage())) {
                return;
            }
            scheduleLanguageReload();
        });
    }

    private void languageUpdated(String locale) {
        PluginLanguageService service = languageService;
        if (service != null) {
            service.invalidate();
        }
        if (plugin.isEnabled()) {
            scheduleLanguageReload();
        }
    }

    private void scheduleLanguageReload() {
        if (!FoliaScheduler.runGlobal(plugin, this::reloadInstalledLanguage)) {
            plugin.getLogger().warning("Updated language files will activate on the next reload or restart because scheduling was unavailable.");
        }
    }

    private void reloadInstalledLanguage() {
        if (languages == null || !reloads.reloadLocalization(Wormholes.settings).applied()) {
            return;
        }
        PluginLanguageService service = languageService;
        if (service != null) {
            service.invalidate();
        }
        reloads.refreshLanguageConsumers();
    }

    private synchronized void selectLanguage(String locale, LocalizationSnapshot snapshot) {
        WormholesSettings updated = Wormholes.settings.withLanguage(locale);
        updated.save(plugin.getDataFolder().toPath());
        Wormholes.settings = updated;
        Wormholes.localization.install(snapshot);
        if (!FoliaScheduler.runGlobal(plugin, this::refreshLanguageItems)) {
            throw new IllegalStateException("Could not schedule Wormholes recipe language refresh");
        }
    }

    private void refreshLanguageItems() {
        if (Wormholes.blockManager != null) {
            Wormholes.blockManager.onLanguageReload();
        }
        if (Wormholes.dimensionalDoorManager != null) {
            Wormholes.dimensionalDoorManager.onLanguageReload();
        }
    }

    public SchedulerRuntime getSchedulerRuntime() {
        return schedulerRuntime;
    }

    static void awaitChatInput(Player player, Consumer<String> callback) {
        CHAT_INPUTS.put(player.getUniqueId(), callback);
    }

    static void clearChatInputs() {
        CHAT_INPUTS.clear();
    }

    static boolean isPaperAsyncChatAvailable(ClassLoader loader) {
        try {
            Class.forName(PAPER_ASYNC_CHAT_EVENT_CLASS, false, loader);
            return true;
        } catch (ClassNotFoundException | LinkageError absent) {
            return false;
        }
    }

    private void registerChatInputListener() {
        if (PAPER_ASYNC_CHAT_AVAILABLE) {
            try {
                Class<?> listenerType = Class.forName("art.arcane.wormholes.door.PaperAsyncChatListener");
                Constructor<?> constructor = listenerType.getDeclaredConstructor(BiFunction.class);
                constructor.setAccessible(true);
                BiFunction<Player, String, Boolean> delivery = WormholesLifecycle::acceptChatInput;
                Listener listener = (Listener) constructor.newInstance(delivery);
                plugin.getServer().getPluginManager().registerEvents(listener, plugin);
                return;
            } catch (ReflectiveOperationException | LinkageError | ClassCastException ex) {
                plugin.getLogger().log(Level.WARNING, "Could not register Paper signed-chat input listener", ex);
            }
        }
        plugin.getServer().getPluginManager().registerEvents(new ChatInputListener(), plugin);
    }

    private static boolean acceptChatInput(Player player, String text) {
        UUID id = player.getUniqueId();
        Consumer<String> consumer = CHAT_INPUTS.remove(id);
        if (consumer == null) {
            return false;
        }
        if (!FoliaScheduler.runEntity(Wormholes.instance, player, () -> consumer.accept(text))) {
            CHAT_INPUTS.putIfAbsent(id, consumer);
            Wormholes.w("Could not deliver chat input from " + player.getName() + "; the prompt remains open for another attempt.");
        }
        return true;
    }

    private static final class ChatInputListener implements Listener {
        @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
        public void onChat(AsyncPlayerChatEvent event) {
            if (acceptChatInput(event.getPlayer(), event.getMessage())) {
                event.setCancelled(true);
            }
        }
    }

    private SchedulerRuntime installSchedulerBridge() {
        SchedulerRuntime runtime = new SchedulerRuntime(
            () -> plugin,
            this::runAsyncTask,
            message -> plugin.getLogger().fine(message),
            message -> plugin.getLogger().warning(message),
            throwable -> plugin.getLogger().log(Level.SEVERE, "Wormholes scheduler error", throwable)
        );

        SchedulerBridge.setSyncScheduler(runtime::s);
        SchedulerBridge.setDelayedSyncScheduler(runtime::s);
        SchedulerBridge.setAsyncScheduler(runnable -> runtime.a(runnable, 0));
        SchedulerBridge.setDelayedAsyncScheduler(runtime::a);
        SchedulerBridge.setSyncRepeatingScheduler(runtime::sr);
        SchedulerBridge.setAsyncRepeatingScheduler(runtime::ar);
        SchedulerBridge.setCancelScheduler(runtime::csr);
        SchedulerBridge.setErrorHandler(throwable -> plugin.getLogger().log(Level.SEVERE, "Wormholes scheduler error", throwable));
        SchedulerBridge.setInfoLogger(message -> plugin.getLogger().info(message));
        return runtime;
    }

    private void runAsyncTask(Runnable runnable) {
        if (!FoliaScheduler.runAsync(plugin, runnable)) {
            plugin.getLogger().warning("An asynchronous Wormholes task was rejected by the scheduler and did not run.");
        }
    }

    private void drain() {
        if (!alreadyDrained.compareAndSet(false, true)) {
            return;
        }

        try {
            diagnostics.stopDebugTelemetryService();
        } catch (Throwable ex) {
            plugin.getLogger().log(Level.WARNING, "Error during DebugTelemetryService stop", ex);
        }

        try {
            diagnostics.stopStatsSnapshotWriter();
        } catch (Throwable ex) {
            plugin.getLogger().log(Level.WARNING, "Error during StatsSnapshotWriter stop", ex);
        }

        try {
            network.stopCaptureRuntime();
        } catch (Throwable ex) {
            plugin.getLogger().log(Level.WARNING, "Error during CaptureRuntime stop", ex);
        }

        shutdownRtpBeforeSchedulers();

        try {
            HandlerList.unregisterAll(plugin);
        } catch (Throwable ex) {
            plugin.getLogger().log(Level.WARNING, "Error unregistering plugin listeners", ex);
        }

        if (commandService != null) {
            try {
                commandService.close();
                commandService = null;
            } catch (Throwable ex) {
                plugin.getLogger().log(Level.WARNING, "Error closing command service", ex);
            }
        }

        network.drain();

        try {
            if (Wormholes.projectionManager != null) {
                Wormholes.projectionManager.shutdown();
            }
        } catch (Throwable ex) {
            plugin.getLogger().log(Level.WARNING, "Error during ProjectionManager shutdown", ex);
        }

        try {
            if (Wormholes.arrivalWarmer != null) {
                Wormholes.arrivalWarmer.shutdown();
            }
        } catch (Throwable ex) {
            plugin.getLogger().log(Level.WARNING, "Error during ArrivalWarmer shutdown", ex);
        }

        shutdownChunkLeasesBeforeSchedulers();

        try {
            if (Wormholes.portalManager != null) {
                Wormholes.portalManager.shutDown();
            }
        } catch (Throwable ex) {
            plugin.getLogger().log(Level.WARNING, "Error during PortalManager shutdown", ex);
        }

        try {
            if (Wormholes.blockManager != null) {
                Wormholes.blockManager.destroyAll();
            }
        } catch (Throwable ex) {
            plugin.getLogger().log(Level.WARNING, "Error during BlockManager teardown", ex);
        }

        PacketEventsRuntime activePacketEvents = packetEventsRuntime;
        if (activePacketEvents != null) {
            activePacketEvents.terminate();
        }

        diagnostics.shutdownMetrics();

        WormholesHud.stop();
        clearStaticServices();
    }

    private void clearStaticServices() {
        packetEventsRuntime = null;
        schedulerRuntime = null;

        if (Wormholes.INSTANCE != null && Wormholes.INSTANCE != plugin) {
            return;
        }

        Wormholes.placeholders = null;
        Wormholes.viewServer = null;
        Wormholes.viewSubscriptions = null;
        Wormholes.remoteViewCache = null;
        Wormholes.traversalService = null;
        Wormholes.portalSyncService = null;
        Wormholes.importExportService = null;
        Wormholes.networkManager = null;
        Wormholes.remotePortalRegistry = null;
        Wormholes.dimensionalDoorManager = null;
        Wormholes.pocketWorldService = null;
        Wormholes.rtpRuntime = null;
        Wormholes.arrivalWarmer = null;
        Wormholes.projectionChangeTracker = null;
        Wormholes.projectionManager = null;
        Wormholes.traversableManager = null;
        Wormholes.portalManager = null;
        Wormholes.wandSelectionManager = null;
        Wormholes.constructionManager = null;
        Wormholes.effectManager = null;
        Wormholes.blockManager = null;
        Wormholes.subsystems = null;
        Wormholes.vaultEconomy = null;
        clearChatInputs();
        Wormholes.instance = null;
        Wormholes.INSTANCE = null;
    }

    public StatsSnapshotWriter getStatsSnapshotWriter() {
        return diagnostics.statsSnapshotWriter();
    }

    boolean toggleDebugTelemetry(String actor) {
        return diagnostics.toggleDebugTelemetry(actor);
    }

    public CaptureRuntime getCaptureRuntime() {
        return network.captureRuntime();
    }

    WormholesCommandService commandService() {
        return commandService;
    }

    PacketEventsRuntime packetEvents() {
        PacketEventsRuntime runtime = packetEventsRuntime;
        if (runtime == null) {
            runtime = new PacketEventsRuntime(plugin);
            packetEventsRuntime = runtime;
        }
        return runtime;
    }

    PacketEventsRuntime packetEventsIfPresent() {
        return packetEventsRuntime;
    }
}
