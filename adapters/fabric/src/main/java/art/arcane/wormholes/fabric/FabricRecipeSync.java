package art.arcane.wormholes.fabric;

import art.arcane.wormholes.modded.MinecraftRecipeBook;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.recipe.v1.sync.RecipeSynchronization;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.crafting.RecipeSerializer;

/**
 * Since 1.21.2 the join packet no longer carries recipes, so recipe viewers on a Fabric client read what Fabric API
 * synchronizes: recipes whose serializer both sides registered for sync. Wormholes recipes report the vanilla crafting
 * serializers, so Wormholes registers every vanilla serializer, and replays the datapack sync, which is when Fabric API
 * sends recipes, after its recipe results change while players are online.
 */
final class FabricRecipeSync implements MinecraftRecipeBook.ClientSync {
    void install() {
        for (RecipeSerializer<?> serializer : BuiltInRegistries.RECIPE_SERIALIZER) {
            Identifier id = BuiltInRegistries.RECIPE_SERIALIZER.getKey(serializer);
            if (id != null && id.getNamespace().equals(Identifier.DEFAULT_NAMESPACE)) {
                RecipeSynchronization.synchronizeRecipeSerializer(serializer);
            }
        }
    }

    @Override
    public void resend(MinecraftServer server) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            ServerLifecycleEvents.SYNC_DATA_PACK_CONTENTS.invoker().onSyncDataPackContents(player, false);
        }
    }
}
