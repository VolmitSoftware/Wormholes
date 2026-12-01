package art.arcane.wormholes;

import art.arcane.optics.view.WorldChangeTracker;
import art.arcane.volmlib.integration.ReloadAware;
import art.arcane.volmlib.integration.ReloadPreparation;
import art.arcane.volmlib.integration.VaultEconomy;
import art.arcane.wormholes.api.traversal.internal.TraversalCostGateway;
import art.arcane.wormholes.config.WormholesSettings;
import art.arcane.wormholes.door.DimensionalDoorManager;
import art.arcane.wormholes.localization.WormholesLocalization;
import art.arcane.wormholes.menu.MenuRoute;
import art.arcane.wormholes.menu.MenuService;
import art.arcane.wormholes.network.ImportExportService;
import art.arcane.wormholes.network.NetworkManager;
import art.arcane.wormholes.network.PortalSyncService;
import art.arcane.wormholes.network.RemotePortalRegistry;
import art.arcane.wormholes.network.TraversalService;
import art.arcane.wormholes.network.view.RemoteViewCache;
import art.arcane.wormholes.network.view.ViewServer;
import art.arcane.wormholes.network.view.ViewSubscriptionManager;
import art.arcane.wormholes.papi.WormholesPlaceholders;
import art.arcane.wormholes.portal.ArrivalWarmer;
import art.arcane.wormholes.portal.ILocalPortal;
import art.arcane.wormholes.portal.rtp.BukkitRtpRuntime;
import art.arcane.wormholes.survival.doors.dimension.PocketWorldService;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.player.Equipment;
import io.github.slimjar.app.builder.SpigotApplicationBuilder;
import org.bukkit.block.data.BlockData;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Logger;

/**
 * The plugin class. Startup, reload and shutdown live in {@link WormholesLifecycle}: the packed jar keeps every class
 * this one names outside its compressed runtime, so this class stays small.
 */
public final class Wormholes extends JavaPlugin implements ReloadAware {
    public static Wormholes INSTANCE;
    public static Wormholes instance;

    public static volatile WormholesSettings settings;
    public static volatile WormholesSubsystems subsystems;
    public static volatile BlockManager blockManager;
    public static volatile EffectManager effectManager;
    public static volatile ConstructionManager constructionManager;
    public static volatile WandSelectionManager wandSelectionManager;
    public static volatile PortalManager portalManager;
    public static volatile TraversableManager traversableManager;
    public static volatile ProjectionManager projectionManager;
    public static volatile WorldChangeTracker projectionChangeTracker;
    public static volatile ArrivalWarmer arrivalWarmer;
    public static volatile BukkitRtpRuntime rtpRuntime;
    public static volatile NetworkManager networkManager;
    public static volatile RemotePortalRegistry remotePortalRegistry;
    public static volatile PortalSyncService<ILocalPortal> portalSyncService;
    public static volatile TraversalService traversalService;
    public static volatile TraversalCostGateway traversalCostGateway;
    public static volatile VaultEconomy vaultEconomy;
    public static volatile RemoteViewCache<BlockData, EntityData<?>, Equipment> remoteViewCache;
    public static volatile ViewSubscriptionManager<BlockData, EntityData<?>, Equipment> viewSubscriptions;
    public static volatile ViewServer viewServer;
    public static volatile ImportExportService importExportService;
    public static volatile PocketWorldService pocketWorldService;
    public static volatile DimensionalDoorManager dimensionalDoorManager;
    public static volatile WormholesLocalization localization;
    public static volatile MenuService menus;
    public static volatile WormholesPlaceholders placeholders;

    private final WormholesLifecycle lifecycle;

    public Wormholes() {
        getLogger().info("Loading dependencies...");
        new SpigotApplicationBuilder(this)
            .build();
        getLogger().info("Dependencies loaded.");
        lifecycle = new WormholesLifecycle(this);
    }

    @Override
    public void onLoad() {
        INSTANCE = this;
        instance = this;
        lifecycle.load();
    }

    @Override
    public void onEnable() {
        lifecycle.enable();
    }

    @Override
    public void onDisable() {
        lifecycle.disable();
    }

    @Override
    public CompletionStage<ReloadPreparation> prepareReload(ReloadAware.PreUnloadReason reason) {
        return lifecycle.prepareReload();
    }

    @Override
    public CompletionStage<Void> cancelReload() {
        return lifecycle.cancelReload();
    }

    @Override
    public CompletionStage<Void> commitReload(ReloadAware.PreUnloadReason reason) {
        return lifecycle.commitReload(reason);
    }

    public int deleteAllPortalsNow() {
        PortalManager activePortalManager = portalManager;
        if (activePortalManager == null) {
            return 0;
        }
        return activePortalManager.deleteAllPortals();
    }

    public ResetResult resetEverythingNow() throws IOException {
        return lifecycle.resetEverythingNow();
    }

    public WormholesLifecycle lifecycle() {
        return lifecycle;
    }

    void reconfigureUpdates() {
        lifecycle.reconfigureUpdates();
    }

    public WormholesSettings getSettings() {
        return settings;
    }






    public void language(CommandSender sender, String[] arguments) {
        lifecycle.language(sender, arguments);
    }

    public static WormholesLocalization text() {
        WormholesLocalization active = localization;
        return active == null ? WormholesLocalization.english() : active;
    }


    public BlockManager getBlockManager() {
        return blockManager;
    }

    public EffectManager getEffectManager() {
        return effectManager;
    }

    public DimensionalDoorManager getDimensionalDoorManager() {
        return dimensionalDoorManager;
    }

    public NetworkManager getNetworkManager() {
        return networkManager;
    }

    public TraversalService getTraversalService() {
        return traversalService;
    }

    public ViewServer getViewServer() {
        return viewServer;
    }

    public void registerListener(Listener listener) {
        getServer().getPluginManager().registerEvents(listener, this);
    }

    public void unregisterListener(Listener listener) {
        HandlerList.unregisterAll(listener);
    }

    public static void v(String message) {
        if (instance == null) {
            return;
        }
        if (!Settings.DEBUG) {
            return;
        }
        instance.getLogger().info(message);
    }

    public static void v(Supplier<String> message) {
        if (instance == null || !Settings.DEBUG) {
            return;
        }
        instance.getLogger().info(message.get());
    }

    public static void i(String message) {
        if (instance == null) {
            return;
        }
        instance.getLogger().info(message);
    }

    public static void w(String message) {
        log().warning(message);
    }

    public static void f(String message) {
        log().severe(message);
    }

    static Logger log() {
        Wormholes active = instance;
        return active == null ? Logger.getLogger("Wormholes") : active.getLogger();
    }

    public static void openMenu(UUID viewerId, MenuRoute route) {
        MenuService active = menus;
        if (active != null) {
            active.open(viewerId, route);
        }
    }

    public static void awaitChatInput(Player player, Consumer<String> callback) {
        if (player == null || callback == null) {
            return;
        }
        WormholesLifecycle.awaitChatInput(player, callback);
    }

    public record ResetResult(int deletedPortals) {
    }


    public boolean toggleDebugTelemetry(String actor) {
        return lifecycle.toggleDebugTelemetry(actor);
    }




}
