package art.arcane.wormholes.modded;

import art.arcane.wormholes.config.toml.RecipesConfig;
import art.arcane.wormholes.door.DoorCraftProduct;
import art.arcane.wormholes.door.DoorForm;
import art.arcane.wormholes.door.DoorItemIdentity;
import art.arcane.wormholes.door.DoorKind;
import art.arcane.wormholes.door.DoorRecipeSpec;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.JsonOps;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class MinecraftDoorRecipeTest {
    private static RegistryOps<JsonElement> ops;

    @BeforeClass
    public static void bootstrap() {
        MinecraftTestBase.bootstrap();
        for (Item item : List.of(Items.BUNDLE, Items.OAK_DOOR, Items.OAK_TRAPDOOR, Items.DARK_OAK_DOOR,
            Items.DARK_OAK_TRAPDOOR, Items.PALE_OAK_DOOR, Items.PALE_OAK_TRAPDOOR, Items.BIRCH_DOOR,
            Items.DARK_PRISMARINE, Items.STONE, Items.DIRT, Items.GLOWSTONE_DUST, Items.BLAZE_ROD)) {
            item.builtInRegistryHolder().bindComponents(DataComponents.COMMON_ITEM_COMPONENTS);
        }
        ops = MinecraftTestAccess.registries().createSerializationContext(JsonOps.INSTANCE);
    }

    @Test
    public void everyProductMintsIndependentIdentities() {
        for (DoorCraftProduct product : DoorCraftProduct.values()) {
            ItemStack first = MinecraftDoorRecipes.mint(product);
            ItemStack second = MinecraftDoorRecipes.mint(product);
            if (product.kind() == DoorKind.PAIR) {
                MinecraftDoorItems.PairKit a = MinecraftDoorItems.kit(first).orElseThrow();
                MinecraftDoorItems.PairKit b = MinecraftDoorItems.kit(second).orElseThrow();
                assertEquals(product.form(), a.form());
                assertNotEquals(a.kitId(), b.kitId());
            } else {
                DoorItemIdentity a = MinecraftDoorItems.identity(first).orElseThrow();
                DoorItemIdentity b = MinecraftDoorItems.identity(second).orElseThrow();
                assertEquals(product.form(), a.form());
                assertEquals(product.kind(), a.kind());
                assertNotEquals(a.itemId(), b.itemId());
            }
        }
    }

    @Test
    public void shapedRecipesAcceptMirrorAndRequireExactEmptyCells() {
        MinecraftDoorRecipes.Grid recipe = definition("""
            {"product": "personal_door", "pattern": ["AB", " C"],
             "key": {"A": "minecraft:stone", "B": "minecraft:dirt", "C": "minecraft:glowstone_dust"}}""").grid();
        assertTrue(recipe.matches(CraftingInput.of(2, 2, List.of(new ItemStack(Items.STONE), new ItemStack(Items.DIRT),
            ItemStack.EMPTY, new ItemStack(Items.GLOWSTONE_DUST)))));
        assertTrue(recipe.matches(CraftingInput.of(2, 2, List.of(new ItemStack(Items.DIRT), new ItemStack(Items.STONE),
            new ItemStack(Items.GLOWSTONE_DUST), ItemStack.EMPTY))));
        assertFalse(recipe.matches(CraftingInput.of(2, 2, List.of(new ItemStack(Items.STONE), new ItemStack(Items.DIRT),
            new ItemStack(Items.STONE), new ItemStack(Items.GLOWSTONE_DUST)))));
    }

    @Test
    public void patternIsTrimmedToItsUsedCells() {
        MinecraftDoorRecipes.Grid recipe = definition("""
            {"product": "pair_kit", "pattern": ["   ", " A ", "   "], "key": {"A": "minecraft:stone"}}""").grid();
        assertEquals(List.of("A"), recipe.rows());
        assertTrue(recipe.matches(CraftingInput.of(1, 1, List.of(new ItemStack(Items.STONE)))));
    }

    @Test
    public void runeSymbolRejectsOrdinaryDarkPrismarine() {
        MinecraftDoorRecipes.Grid recipe = definition("""
            {"product": "pair_kit", "pattern": ["R"], "key": {}, "rune": "R"}""").grid();
        assertTrue(recipe.matches(CraftingInput.of(1, 1, List.of(MinecraftPortalItemsTest.english().wormholeRune()))));
        assertFalse(recipe.matches(CraftingInput.of(1, 1, List.of(new ItemStack(Items.DARK_PRISMARINE)))));
    }

    @Test(expected = IllegalArgumentException.class)
    public void runeSymbolCannotAlsoBeAKeyIngredient() {
        definition("""
            {"product": "pair_kit", "pattern": ["R"], "key": {"R": "minecraft:stone"}, "rune": "R"}""").grid();
    }

    @Test(expected = IllegalArgumentException.class)
    public void unusedKeySymbolsAreRejected() {
        definition("""
            {"product": "pair_kit", "pattern": ["A"], "key": {"A": "minecraft:stone", "B": "minecraft:dirt"}}""").grid();
    }

    @Test
    public void unknownProductFailsToDecode() {
        JsonElement json = JsonParser.parseString("""
            {"product": "return_door", "pattern": ["A"], "key": {"A": "minecraft:stone"}}""");
        assertTrue(MinecraftDoorRecipes.Definition.CODEC.codec().parse(ops, json).isError());
    }

    @Test
    public void definitionRoundTripsThroughItsCodec() {
        MinecraftDoorRecipes.Definition decoded = definition("""
            {"product": "public_trapdoor", "pattern": ["RAR"], "key": {"A": "minecraft:stone"}, "rune": "R"}""");
        JsonElement encoded = MinecraftDoorRecipes.Definition.CODEC.codec().encodeStart(ops, decoded).getOrThrow();
        assertEquals(decoded, MinecraftDoorRecipes.Definition.CODEC.codec().parse(ops, encoded).getOrThrow());
    }

    @Test
    public void shippedDoorRecipesMatchTheBukkitDefaults() throws IOException {
        for (DoorCraftProduct product : DoorCraftProduct.values()) {
            JsonObject json = shipped(product.recipeName());
            assertEquals("wormholes:door", json.get("type").getAsString());
            assertEquals(product.name().toLowerCase(Locale.ROOT), json.get("product").getAsString());
            DoorRecipeSpec spec = product.defaultSpec();
            List<String> pattern = new ArrayList<>();
            for (JsonElement row : json.getAsJsonArray("pattern")) {
                pattern.add(row.getAsString());
            }
            assertEquals(product.name(), spec.shape().rows(), pattern);
            JsonObject key = json.getAsJsonObject("key");
            for (Map.Entry<Character, String> ingredient : spec.ingredients().entrySet()) {
                String symbol = String.valueOf(ingredient.getKey());
                String expected = switch (ingredient.getValue()) {
                    case "#wormhole-rune" -> null;
                    case "#doors" -> "#minecraft:doors";
                    case "#trapdoors" -> "#minecraft:wooden_trapdoors";
                    default -> "minecraft:" + ingredient.getValue().toLowerCase(Locale.ROOT);
                };
                if (expected == null) {
                    assertEquals(product.name(), symbol, json.get("rune").getAsString());
                    assertFalse(key.has(symbol));
                } else {
                    assertEquals(product.name() + " " + symbol, expected, key.get(symbol).getAsString());
                }
            }
            assertEquals(product.name(), spec.ingredients().size(), key.size() + (json.has("rune") ? 1 : 0));
        }
        for (DoorForm form : DoorForm.values()) {
            JsonObject json = shipped(form == DoorForm.DOOR ? "dimensional_door_skin" : "dimensional_trapdoor_skin");
            assertEquals("wormholes:door_skin", json.get("type").getAsString());
            assertEquals(form.name().toLowerCase(Locale.ROOT), json.get("form").getAsString());
        }
        JsonObject wand = shipped("portal_wand");
        assertEquals("wormholes:wand", wand.get("type").getAsString());
        JsonArray rows = wand.getAsJsonArray("pattern");
        assertEquals(List.of("G G", " B ", " G "), List.of(rows.get(0).getAsString(), rows.get(1).getAsString(), rows.get(2).getAsString()));
    }

    @Test
    public void reskinPreservesIdentityAndRejectsFormChanges() {
        DoorItemIdentity identity = DoorItemIdentity.newPersonal();
        CraftingInput input = CraftingInput.of(2, 1, List.of(MinecraftDoorItems.door(identity), new ItemStack(Items.BIRCH_DOOR)));
        ItemStack output = MinecraftDoorRecipes.skin(DoorForm.DOOR, input);
        assertTrue(output.is(Items.BIRCH_DOOR));
        assertEquals(identity, MinecraftDoorItems.identity(output).orElseThrow());
        assertTrue(MinecraftDoorRecipes.skin(DoorForm.TRAPDOOR, input).isEmpty());
        CraftingInput duplicate = CraftingInput.of(2, 1, List.of(MinecraftDoorItems.door(identity), MinecraftDoorItems.door(identity)));
        assertTrue(MinecraftDoorRecipes.skin(DoorForm.DOOR, duplicate).isEmpty());
    }

    @Test
    public void configTogglesDisableProductsAndSkins() {
        RecipesConfig recipes = new RecipesConfig();
        recipes.personalDoor.enabled = false;
        recipes.trapdoorSkin.enabled = false;
        MinecraftDoorRecipes.ProductRecipe personal = product("personal_door");
        MinecraftDoorRecipes.ProductRecipe pair = product("pair_kit");
        assertFalse(personal.enabled(recipes));
        assertTrue(pair.enabled(recipes));
        assertFalse(personal.isSpecial());
        assertFalse(personal.placementInfo().isImpossibleToPlace());
    }

    private static MinecraftDoorRecipes.Definition definition(String json) {
        DataResult<MinecraftDoorRecipes.Definition> decoded = MinecraftDoorRecipes.Definition.CODEC.codec().parse(ops, JsonParser.parseString(json));
        return decoded.getOrThrow();
    }

    private static MinecraftDoorRecipes.ProductRecipe product(String name) {
        JsonElement json = JsonParser.parseString("{\"product\": \"" + name + "\", \"pattern\": [\"A\"], \"key\": {\"A\": \"minecraft:stone\"}}");
        return MinecraftDoorRecipes.ProductRecipe.CODEC.codec().parse(ops, json).getOrThrow();
    }

    private static JsonObject shipped(String name) throws IOException {
        try (InputStream stream = MinecraftDoorRecipeTest.class.getResourceAsStream("/data/wormholes/recipe/" + name + ".json")) {
            assertNotNull("Missing shipped recipe " + name, stream);
            try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                return JsonParser.parseReader(reader).getAsJsonObject();
            }
        }
    }
}
