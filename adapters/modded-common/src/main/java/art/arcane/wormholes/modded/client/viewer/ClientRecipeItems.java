package art.arcane.wormholes.modded.client.viewer;

import art.arcane.wormholes.modded.MinecraftItemKeys;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.recipebook.RecipeCollection;
import net.minecraft.util.context.ContextMap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.display.RecipeDisplay;
import net.minecraft.world.item.crafting.display.RecipeDisplayEntry;
import net.minecraft.world.item.crafting.display.ShapedCraftingRecipeDisplay;
import net.minecraft.world.item.crafting.display.ShapelessCraftingRecipeDisplay;
import net.minecraft.world.item.crafting.display.SlotDisplay;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;

import java.util.ArrayList;
import java.util.List;

/**
 * Since 1.21.2 only the recipe book reaches every client, whatever the loader syncs, so the Wormholes items come from
 * the recipe displays it holds: Wormholes results and the Wormholes stacks among their ingredients.
 */
final class ClientRecipeItems {
    private ClientRecipeItems() {
    }

    static List<ItemStack> collect(Minecraft minecraft) {
        if (minecraft.level == null || minecraft.player == null) {
            return List.of();
        }
        ContextMap context = SlotDisplayContext.fromLevel(minecraft.level);
        List<ItemStack> found = new ArrayList<>();
        for (RecipeCollection collection : minecraft.player.getRecipeBook().getCollections()) {
            for (RecipeDisplayEntry entry : collection.getRecipes()) {
                List<ItemStack> results = entry.resultItems(context);
                if (results.stream().noneMatch(stack -> MinecraftItemKeys.key(stack) != null)) {
                    continue;
                }
                found.addAll(results);
                for (SlotDisplay ingredient : ingredients(entry.display())) {
                    found.addAll(ingredient.resolveForStacks(context));
                }
            }
        }
        return found;
    }

    private static List<SlotDisplay> ingredients(RecipeDisplay display) {
        if (display instanceof ShapedCraftingRecipeDisplay shaped) {
            return shaped.ingredients();
        }
        return display instanceof ShapelessCraftingRecipeDisplay shapeless ? shapeless.ingredients() : List.of();
    }
}
