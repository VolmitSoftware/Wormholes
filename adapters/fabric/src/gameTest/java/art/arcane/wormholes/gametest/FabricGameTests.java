package art.arcane.wormholes.gametest;

import art.arcane.wormholes.fabric.WormholesFabric;
import art.arcane.wormholes.modded.RuntimeBaselineEnvironment;
import art.arcane.wormholes.modded.WormholesGameTests;
import art.arcane.wormholes.modded.WormholesModRuntime;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.impl.recipe.sync.RecipeSyncImpl;
import net.fabricmc.fabric.impl.recipe.sync.SyncedSerializerAwarePreparedRecipe;
import net.fabricmc.fabric.mixin.recipe.sync.RecipeManagerAccessor;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeSerializer;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

public final class FabricGameTests implements ModInitializer {
    private MinecraftServer attachedServer;

    @Override
    public void onInitialize() {
        Registry.register(BuiltInRegistries.TEST_ENVIRONMENT_DEFINITION_TYPE, RuntimeBaselineEnvironment.ID, RuntimeBaselineEnvironment.CODEC);
        ServerTickEvents.END_SERVER_TICK.register(this::attach);
        WormholesGameTests.loaderRecipes = FabricGameTests::syncedRecipes;
    }

    // The recipes Fabric API's recipe sync sends: those indexed under every serializer registered for sync.
    private static Collection<RecipeHolder<?>> syncedRecipes(MinecraftServer server) {
        SyncedSerializerAwarePreparedRecipe recipes = (SyncedSerializerAwarePreparedRecipe) ((RecipeManagerAccessor) server.getRecipeManager()).getRecipes();
        List<RecipeHolder<?>> synced = new ArrayList<>();
        for (RecipeSerializer<?> serializer : RecipeSyncImpl.getSyncedSerializers()) {
            List<RecipeHolder<?>> bySerializer = recipes.fabric_getRecipesBySyncedSerializer(serializer);
            if (bySerializer != null) {
                synced.addAll(bySerializer);
            }
        }
        return synced;
    }

    private void attach(MinecraftServer server) {
        if (attachedServer == server) {
            return;
        }
        for (ModInitializer initializer : FabricLoader.getInstance().getEntrypoints("main", ModInitializer.class)) {
            if (initializer instanceof WormholesFabric) {
                try {
                    Field field = WormholesFabric.class.getDeclaredField("runtime");
                    field.setAccessible(true);
                    WormholesGameTests.attach(server, (WormholesModRuntime) field.get(initializer));
                    attachedServer = server;
                    return;
                } catch (ReflectiveOperationException failure) {
                    throw new IllegalStateException("Could not attach GameTests to the production Fabric runtime", failure);
                }
            }
        }
        throw new IllegalStateException("The Wormholes production Fabric initializer is not loaded");
    }
}
