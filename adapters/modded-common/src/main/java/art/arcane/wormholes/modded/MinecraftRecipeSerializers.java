package art.arcane.wormholes.modded;

import com.mojang.serialization.MapCodec;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeSerializer;

import java.util.function.BiConsumer;

/**
 * Serializers that read the Wormholes recipes under data/wormholes/recipe; each loader registers them at startup. The
 * recipes report the vanilla crafting serializers, so recipe syncs and recipe viewers only ever see vanilla crafting
 * recipes and these serializers never write anything.
 */
public final class MinecraftRecipeSerializers {
    public static final RecipeSerializer<MinecraftWandRecipe> WAND = serializer(MinecraftWandRecipe.CODEC);
    public static final RecipeSerializer<MinecraftDoorRecipes.ProductRecipe> DOOR = serializer(MinecraftDoorRecipes.ProductRecipe.CODEC);
    public static final RecipeSerializer<MinecraftDoorRecipes.SkinRecipe> DOOR_SKIN = serializer(MinecraftDoorRecipes.SkinRecipe.CODEC);

    private MinecraftRecipeSerializers() {
    }

    public static void register(BiConsumer<Identifier, RecipeSerializer<?>> registrar) {
        registrar.accept(Identifier.fromNamespaceAndPath("wormholes", "wand"), WAND);
        registrar.accept(Identifier.fromNamespaceAndPath("wormholes", "door"), DOOR);
        registrar.accept(Identifier.fromNamespaceAndPath("wormholes", "door_skin"), DOOR_SKIN);
    }

    private static <T extends Recipe<?>> RecipeSerializer<T> serializer(MapCodec<T> codec) {
        return new RecipeSerializer<>(codec, StreamCodec.<RegistryFriendlyByteBuf, T>of((buffer, recipe) -> {
            throw new UnsupportedOperationException("Wormholes recipes travel as vanilla crafting recipes");
        }, buffer -> {
            throw new UnsupportedOperationException("Wormholes recipes travel as vanilla crafting recipes");
        }));
    }
}
