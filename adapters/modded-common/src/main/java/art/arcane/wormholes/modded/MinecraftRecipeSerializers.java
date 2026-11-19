package art.arcane.wormholes.modded;

import com.mojang.serialization.MapCodec;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.ShapelessRecipe;

import java.util.function.BiConsumer;

/** Serializers for the Wormholes recipes shipped under data/wormholes/recipe; each loader registers them at startup. */
public final class MinecraftRecipeSerializers {
    public static final RecipeSerializer<ShapedRecipe> WAND = serializer(MinecraftWandRecipe.CODEC);
    public static final RecipeSerializer<ShapedRecipe> DOOR = serializer(MinecraftDoorRecipes.ProductRecipe.CODEC);
    public static final RecipeSerializer<ShapelessRecipe> DOOR_SKIN = serializer(MinecraftDoorRecipes.SkinRecipe.CODEC);

    private MinecraftRecipeSerializers() {
    }

    public static void register(BiConsumer<Identifier, RecipeSerializer<?>> registrar) {
        registrar.accept(Identifier.fromNamespaceAndPath("wormholes", "wand"), WAND);
        registrar.accept(Identifier.fromNamespaceAndPath("wormholes", "door"), DOOR);
        registrar.accept(Identifier.fromNamespaceAndPath("wormholes", "door_skin"), DOOR_SKIN);
    }

    // ShapedRecipe and ShapelessRecipe pin getSerializer() to their own type, so the subclass codecs are typed as the
    // vanilla base. Recipe dispatch only hands each codec recipes whose getSerializer() returned it, so encode always
    // receives the subclass.
    @SuppressWarnings("unchecked")
    private static <B extends Recipe<?>, T extends B> RecipeSerializer<B> serializer(MapCodec<T> codec) {
        MapCodec<B> base = (MapCodec<B>) (MapCodec<?>) codec;
        return new RecipeSerializer<>(base, ByteBufCodecs.fromCodecWithRegistries(base.codec()));
    }
}
