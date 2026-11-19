package art.arcane.wormholes.modded;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.ShapedRecipePattern;
import net.minecraft.world.item.crafting.display.RecipeDisplay;
import net.minecraft.world.item.crafting.display.ShapedCraftingRecipeDisplay;
import net.minecraft.world.item.crafting.display.SlotDisplay;
import net.minecraft.world.level.Level;

import java.util.List;

/** The Portal Wand recipe. Its grid comes from data; the result is the wand in the current server language. */
public final class MinecraftWandRecipe extends ShapedRecipe {
    static final MapCodec<MinecraftWandRecipe> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
        ShapedRecipePattern.MAP_CODEC.forGetter(MinecraftWandRecipe::pattern)
    ).apply(instance, MinecraftWandRecipe::new));

    private final ShapedRecipePattern pattern;

    private MinecraftWandRecipe(ShapedRecipePattern pattern) {
        super(new Recipe.CommonInfo(true), new CraftingRecipe.CraftingBookInfo(CraftingBookCategory.MISC, ""), pattern,
            new ItemStackTemplate(Items.BLAZE_ROD));
        this.pattern = pattern;
    }

    private ShapedRecipePattern pattern() {
        return pattern;
    }

    static ItemStack wand() {
        MinecraftPortalItems items = MinecraftRecipeBook.items();
        if (items != null) {
            return items.wand();
        }
        ItemStack wand = new ItemStack(Items.BLAZE_ROD);
        wand.set(DataComponents.CUSTOM_DATA, CustomData.of(MinecraftPortalTools.WAND_IDENTITY.copy()));
        return wand;
    }

    @Override
    public RecipeSerializer<ShapedRecipe> getSerializer() {
        return MinecraftRecipeSerializers.WAND;
    }

    @Override
    public boolean matches(CraftingInput input, Level level) {
        return MinecraftRecipeBook.permits(level, this) && super.matches(input, level);
    }

    @Override
    public ItemStack assemble(CraftingInput input) {
        return wand();
    }

    @Override
    public List<RecipeDisplay> display() {
        ShapedCraftingRecipeDisplay shaped = (ShapedCraftingRecipeDisplay) super.display().getFirst();
        return List.of(new ShapedCraftingRecipeDisplay(shaped.width(), shaped.height(), shaped.ingredients(),
            new SlotDisplay.ItemStackSlotDisplay(ItemStackTemplate.fromNonEmptyStack(wand())), shaped.craftingStation()));
    }
}
