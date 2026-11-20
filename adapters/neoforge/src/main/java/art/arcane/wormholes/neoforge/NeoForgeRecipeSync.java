package art.arcane.wormholes.neoforge;

import art.arcane.wormholes.modded.MinecraftRecipeBook;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.crafting.RecipeType;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;

import java.util.HashSet;
import java.util.Set;

/**
 * Since 1.21.2 the join packet no longer carries recipes, so recipe viewers on a NeoForge client read what NeoForge's
 * recipe sync sends: only the recipe types some server mod asked for. Wormholes asks for every vanilla type, since JEI
 * drops its own fallback for all types once any synced type arrives, and sends them again when its recipe results
 * change while players are online.
 */
final class NeoForgeRecipeSync implements MinecraftRecipeBook.ClientSync {
    private volatile Set<RecipeType<?>> requested = Set.of();

    void install() {
        NeoForge.EVENT_BUS.addListener((OnDatapackSyncEvent event) -> event.sendRecipes(vanillaTypes()));
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, (OnDatapackSyncEvent event) ->
            requested = Set.copyOf(event.getRecipeTypesToSend()));
    }

    @Override
    public void resend(MinecraftServer server) {
        Set<RecipeType<?>> types = new HashSet<>(requested);
        types.addAll(vanillaTypes());
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            CommonHooks.sendRecipes(player, types, server.getRecipeManager().recipeMap());
        }
    }

    private static Set<RecipeType<?>> vanillaTypes() {
        Set<RecipeType<?>> types = new HashSet<>();
        for (RecipeType<?> type : BuiltInRegistries.RECIPE_TYPE) {
            Identifier id = BuiltInRegistries.RECIPE_TYPE.getKey(type);
            if (id != null && id.getNamespace().equals(Identifier.DEFAULT_NAMESPACE)) {
                types.add(type);
            }
        }
        return types;
    }
}
