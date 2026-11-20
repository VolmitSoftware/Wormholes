package art.arcane.wormholes.modded;

import art.arcane.volmlib.util.localization.LocalizationSnapshot;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Grants the data-driven Wormholes recipes to players and gates them on the live config. A recipe that the config or
 * Dimensional Doors turns off stays loaded, so datapacks and recipe tools still see it, but it never matches and is
 * taken out of every recipe book. Clients receive every Wormholes recipe as a vanilla crafting recipe through the
 * loader's recipe sync, which is what JEI, EMI and REI read.
 */
public final class MinecraftRecipeBook implements AutoCloseable {
    private static final Map<MinecraftServer, MinecraftRecipeBook> ACTIVE = new ConcurrentHashMap<>();

    private final WormholesModRuntime runtime;
    private volatile ClientSync clientSync = ClientSync.NONE;
    private MinecraftServer server;
    private LocalizationSnapshot language;

    public MinecraftRecipeBook(WormholesModRuntime runtime) {
        this.runtime = runtime;
    }

    public static MinecraftRecipeBook forServer(MinecraftServer server) {
        return ACTIVE.get(server);
    }

    /** Client levels have no server and always match; on a server only an open, enabled recipe matches. */
    static boolean permits(Level level, Recipe<?> recipe) {
        MinecraftServer server = level.getServer();
        if (server == null) {
            return true;
        }
        MinecraftRecipeBook book = ACTIVE.get(server);
        return book != null && book.enabled(recipe);
    }

    /** Items in the language of the running server, or null when no Wormholes runtime is open. */
    static MinecraftPortalItems items() {
        return ACTIVE.values().stream().findFirst()
            .map(book -> new MinecraftPortalItems(book.server.registryAccess(), book.runtime.localization().snapshot(null)))
            .orElse(null);
    }

    /** Puts the live result stacks into the vanilla recipes that clients receive. */
    public static void showResults(Collection<RecipeHolder<?>> recipes) {
        for (RecipeHolder<?> holder : recipes) {
            if (holder.value() instanceof Synced synced) {
                synced.showResult();
            }
        }
    }

    public void clientSync(ClientSync sync) {
        clientSync = Objects.requireNonNull(sync, "sync");
    }

    public void open(MinecraftServer server) {
        this.server = server;
        ACTIVE.put(server, this);
        refresh();
    }

    @Override
    public void close() {
        if (server == null) {
            return;
        }
        ACTIVE.remove(server, this);
        server = null;
    }

    public void tick() {
        if (server != null && runtime.localization().snapshot(null) != language) {
            refresh();
        }
    }

    public List<RecipeHolder<?>> sharedRecipes() {
        List<RecipeHolder<?>> shared = new ArrayList<>(1);
        for (RecipeHolder<?> holder : server.getRecipeManager().getRecipes()) {
            if (holder.value() instanceof MinecraftWandRecipe) {
                shared.add(holder);
            }
        }
        return List.copyOf(shared);
    }

    public List<RecipeHolder<?>> doorRecipes() {
        return doorRecipes(true);
    }

    public void refresh() {
        runtime.requireServerThread();
        language = runtime.localization().snapshot(null);
        server.getRecipeManager().finalizeRecipeLoading(server.getWorldData().enabledFeatures());
        clientSync.resend(server);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            player.getRecipeBook().sendInitialRecipeBook(player);
            synchronize(player);
        }
    }

    public void synchronizeAll() {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            synchronize(player);
        }
    }

    public void synchronize(ServerPlayer player) {
        List<RecipeHolder<?>> shared = sharedRecipes();
        if (!shared.isEmpty()) {
            player.awardRecipes(shared);
        }
        List<RecipeHolder<?>> disabled = doorRecipes(false);
        if (!disabled.isEmpty()) {
            player.resetRecipes(disabled);
        }
        List<RecipeHolder<?>> doors = doorRecipes(true);
        if (doors.isEmpty()) {
            return;
        }
        if (runtime.doors().canCraft(player)) {
            player.awardRecipes(doors);
        } else {
            player.resetRecipes(doors);
        }
    }

    private List<RecipeHolder<?>> doorRecipes(boolean enabled) {
        List<RecipeHolder<?>> doors = new ArrayList<>();
        for (RecipeHolder<?> holder : server.getRecipeManager().getRecipes()) {
            if (holder.value() instanceof MinecraftDoorRecipes.DoorRecipe && enabled(holder.value()) == enabled) {
                doors.add(holder);
            }
        }
        return List.copyOf(doors);
    }

    private boolean enabled(Recipe<?> recipe) {
        if (!(recipe instanceof MinecraftDoorRecipes.DoorRecipe door)) {
            return true;
        }
        return runtime.doors().enabled() && door.enabled(runtime.configuration().settings().getRecipes());
    }

    /** A Wormholes recipe whose vanilla result, the one clients receive, is built from the running server. */
    public interface Synced {
        void showResult();
    }

    /** The loader's recipe sync; it sends the current recipes to every player again. */
    public interface ClientSync {
        ClientSync NONE = server -> {
        };

        void resend(MinecraftServer server);
    }
}
