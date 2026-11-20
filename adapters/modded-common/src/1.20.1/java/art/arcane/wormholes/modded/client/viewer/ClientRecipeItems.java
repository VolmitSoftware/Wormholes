package art.arcane.wormholes.modded.client.viewer;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;

import java.util.ArrayList;
import java.util.List;

/** The results and ingredient stacks of the Wormholes recipes in the client's recipe manager. */
final class ClientRecipeItems {
    private static final String NAMESPACE = "wormholes";

    private ClientRecipeItems() {
    }

    static List<ItemStack> collect(Minecraft minecraft) {
        ClientPacketListener connection = minecraft.getConnection();
        if (connection == null) {
            return List.of();
        }
        List<ItemStack> found = new ArrayList<>();
        for (Recipe<?> recipe : connection.getRecipeManager().getRecipes()) {
            if (!NAMESPACE.equals(recipe.getId().getNamespace())) {
                continue;
            }
            found.add(recipe.getResultItem(connection.registryAccess()));
            for (Ingredient ingredient : recipe.getIngredients()) {
                if (!tagged(ingredient)) {
                    found.addAll(List.of(ingredient.getItems()));
                }
            }
        }
        return found;
    }

    // Ingredient.getItems() keeps its first answer, and on joining a server the recipes arrive before the tags, so a
    // tag ingredient resolved here would stay empty for recipe viewers. Wormholes stacks are never tag entries.
    private static boolean tagged(Ingredient ingredient) {
        JsonElement json = ingredient.toJson();
        JsonArray values = json.isJsonArray() ? json.getAsJsonArray() : new JsonArray();
        if (!json.isJsonArray()) {
            values.add(json);
        }
        for (JsonElement value : values) {
            if (value.isJsonObject() && value.getAsJsonObject().has("tag")) {
                return true;
            }
        }
        return false;
    }
}
