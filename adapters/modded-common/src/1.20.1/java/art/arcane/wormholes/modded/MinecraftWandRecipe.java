package art.arcane.wormholes.modded;

import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.level.Level;

/** A shaped recipe whose result is the Portal Wand, named in the server language at the moment it is crafted. */
public final class MinecraftWandRecipe extends ShapedRecipe implements MinecraftRecipeBook.Synced {
    MinecraftWandRecipe(ResourceLocation id, MinecraftDoorRecipes.Grid grid) {
        super(id, "", CraftingBookCategory.MISC, grid.width(), grid.rows().size(), grid.ingredients(), new ItemStack(Items.BLAZE_ROD), true);
    }

    @Override
    public boolean matches(CraftingContainer input, Level level) {
        return super.matches(input, level) && MinecraftRecipeBook.permits(level, this);
    }

    @Override
    public ItemStack assemble(CraftingContainer input, RegistryAccess registries) {
        MinecraftPortalItems items = MinecraftRecipeBook.items();
        return items == null ? ItemStack.EMPTY : items.wand();
    }

    @Override
    public ItemStack getResultItem(RegistryAccess registries) {
        MinecraftPortalItems items = MinecraftRecipeBook.items();
        return items == null ? super.getResultItem(registries) : items.wand();
    }

    @Override
    public RecipeSerializer<?> getSerializer() {
        return MinecraftRecipeSerializers.WAND;
    }

    @Override
    public Recipe<?> clientForm(MinecraftPortalItems items) {
        return new ShapedRecipe(getId(), "", CraftingBookCategory.MISC, getWidth(), getHeight(), getIngredients(), items.wand(), true);
    }
}
