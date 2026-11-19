package art.arcane.wormholes.modded;

import art.arcane.volmlib.util.localization.LocalizationSnapshot;
import net.minecraft.network.protocol.game.ClientboundUpdateRecipesPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Applies the Wormholes settings to the recipes loaded from data: door recipes follow the door toggles and each player's
 * crafting permission, and every Wormholes recipe reaches clients as a vanilla crafting recipe with its live result.
 */
public final class MinecraftRecipeBook implements AutoCloseable {
    private static final Map<MinecraftServer, MinecraftRecipeBook> ACTIVE = new ConcurrentHashMap<>();

    private final WormholesModRuntime runtime;
    private MinecraftServer server;
    private LocalizationSnapshot language;

    public MinecraftRecipeBook(WormholesModRuntime runtime) {
        this.runtime = runtime;
    }

    public static MinecraftRecipeBook forServer(MinecraftServer server) {
        return ACTIVE.get(server);
    }

    /** Client copies always match so the client book can light them up; the server decides whether the craft happens. */
    public static boolean permits(Level level, Recipe<?> recipe) {
        MinecraftServer owner = level.getServer();
        if (owner == null) {
            return true;
        }
        MinecraftRecipeBook book = ACTIVE.get(owner);
        return book != null && book.enabled(recipe);
    }

    static MinecraftPortalItems items() {
        MinecraftRecipeBook book = active();
        return book == null ? null : MinecraftPortalItems.of(book.runtime);
    }

    public static Collection<Recipe<?>> clientRecipes(Collection<Recipe<?>> recipes) {
        MinecraftRecipeBook book = active();
        MinecraftPortalItems items = book == null ? null : MinecraftPortalItems.of(book.runtime);
        List<Recipe<?>> shown = new ArrayList<>(recipes.size());
        for (Recipe<?> recipe : recipes) {
            if (!(recipe instanceof Synced synced)) {
                shown.add(recipe);
            } else if (items != null && book.enabled(recipe)) {
                shown.add(synced.clientForm(items));
            }
        }
        return shown;
    }

    // Recipe results and the recipe packet have no server handle; a JVM runs at most one Wormholes server.
    private static MinecraftRecipeBook active() {
        return ACTIVE.values().stream().findFirst().orElse(null);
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

    public List<Recipe<?>> sharedRecipes() {
        List<Recipe<?>> shared = new ArrayList<>(1);
        for (Recipe<?> recipe : server.getRecipeManager().getRecipes()) {
            if (recipe instanceof MinecraftWandRecipe) {
                shared.add(recipe);
            }
        }
        return shared;
    }

    public List<Recipe<?>> doorRecipes() {
        List<Recipe<?>> doors = new ArrayList<>();
        for (Recipe<?> recipe : server.getRecipeManager().getRecipes()) {
            if (recipe instanceof MinecraftDoorRecipes.DoorRecipe && enabled(recipe)) {
                doors.add(recipe);
            }
        }
        return doors;
    }

    /** Resends the recipes and every player's book after a settings or language change. */
    public void refresh() {
        runtime.requireServerThread();
        language = runtime.localization().snapshot(null);
        ClientboundUpdateRecipesPacket recipes = new ClientboundUpdateRecipesPacket(server.getRecipeManager().getRecipes());
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            player.connection.send(recipes);
            player.getRecipeBook().sendInitialRecipeBook(player);
            synchronize(player);
        }
    }

    /** A datapack reload already resent the recipes; grant or revoke whatever it added or changed. */
    public void reloaded() {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            synchronize(player);
        }
    }

    public void synchronize(ServerPlayer player) {
        List<Recipe<?>> granted = new ArrayList<>();
        List<Recipe<?>> revoked = new ArrayList<>();
        boolean crafter = runtime.doors().canCraft(player);
        for (Recipe<?> recipe : server.getRecipeManager().getRecipes()) {
            if (recipe instanceof MinecraftWandRecipe) {
                granted.add(recipe);
            } else if (recipe instanceof MinecraftDoorRecipes.DoorRecipe) {
                (crafter && enabled(recipe) ? granted : revoked).add(recipe);
            }
        }
        player.awardRecipes(granted);
        player.resetRecipes(revoked);
    }

    private boolean enabled(Recipe<?> recipe) {
        if (!(recipe instanceof MinecraftDoorRecipes.DoorRecipe door)) {
            return true;
        }
        return runtime.doors().enabled() && door.enabled(runtime.configuration().settings().getRecipes());
    }

    /** A Wormholes recipe as clients see it: a vanilla crafting recipe carrying the current item names. */
    interface Synced {
        Recipe<?> clientForm(MinecraftPortalItems items);
    }
}
