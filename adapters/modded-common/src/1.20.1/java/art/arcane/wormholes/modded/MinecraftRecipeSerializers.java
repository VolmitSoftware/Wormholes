package art.arcane.wormholes.modded;

import com.google.gson.JsonObject;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeSerializer;

import java.util.function.BiConsumer;
import java.util.function.BiFunction;

/**
 * Serializers for the Wormholes recipes under data/wormholes/recipes. The recipes never travel under these ids:
 * {@link MinecraftRecipeBook#clientRecipes} swaps each one for a vanilla crafting recipe before it is sent, so players
 * without Wormholes installed can still join and use the recipe book.
 */
public final class MinecraftRecipeSerializers {
    public static final RecipeSerializer<MinecraftWandRecipe> WAND = new Serializer<>((id, json) ->
        new MinecraftWandRecipe(id, MinecraftDoorRecipes.grid(json, false)));
    public static final RecipeSerializer<MinecraftDoorRecipes.ProductRecipe> DOOR = new Serializer<>((id, json) ->
        new MinecraftDoorRecipes.ProductRecipe(id, MinecraftDoorRecipes.product(json), MinecraftDoorRecipes.grid(json, true)));
    public static final RecipeSerializer<MinecraftDoorRecipes.SkinRecipe> DOOR_SKIN = new Serializer<>((id, json) ->
        new MinecraftDoorRecipes.SkinRecipe(id, MinecraftDoorRecipes.form(json)));

    private MinecraftRecipeSerializers() {
    }

    public static void register(BiConsumer<ResourceLocation, RecipeSerializer<?>> registrar) {
        registrar.accept(new ResourceLocation("wormholes", "wand"), WAND);
        registrar.accept(new ResourceLocation("wormholes", "door"), DOOR);
        registrar.accept(new ResourceLocation("wormholes", "door_skin"), DOOR_SKIN);
    }

    private record Serializer<T extends Recipe<?>>(BiFunction<ResourceLocation, JsonObject, T> reader) implements RecipeSerializer<T> {
        @Override
        public T fromJson(ResourceLocation id, JsonObject json) {
            return reader.apply(id, json);
        }

        @Override
        public T fromNetwork(ResourceLocation id, FriendlyByteBuf buffer) {
            throw new UnsupportedOperationException("Wormholes recipes are sent to clients as vanilla crafting recipes");
        }

        @Override
        public void toNetwork(FriendlyByteBuf buffer, T recipe) {
            throw new UnsupportedOperationException("Wormholes recipes are sent to clients as vanilla crafting recipes");
        }
    }
}
