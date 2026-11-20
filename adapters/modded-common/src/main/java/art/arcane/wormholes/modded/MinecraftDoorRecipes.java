package art.arcane.wormholes.modded;

import art.arcane.wormholes.config.toml.RecipeConfig;
import art.arcane.wormholes.config.toml.RecipesConfig;
import art.arcane.wormholes.config.toml.ReskinRecipeConfig;
import art.arcane.wormholes.door.DoorCraftProduct;
import art.arcane.wormholes.door.DoorForm;
import art.arcane.wormholes.door.DoorItemIdentity;
import art.arcane.wormholes.door.DoorKind;
import art.arcane.wormholes.modded.mixin.ShapedResultAccess;
import art.arcane.wormholes.modded.mixin.ShapelessResultAccess;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.RegistryOps;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.inventory.RecipeBookMenu;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.ShapedRecipePattern;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import net.minecraft.world.item.crafting.display.RecipeDisplay;
import net.minecraft.world.item.crafting.display.ShapedCraftingRecipeDisplay;
import net.minecraft.world.item.crafting.display.ShapelessCraftingRecipeDisplay;
import net.minecraft.world.item.crafting.display.SlotDisplay;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.TrapDoorBlock;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

public final class MinecraftDoorRecipes {
    private static final Recipe.CommonInfo COMMON = new Recipe.CommonInfo(true);
    private static final CraftingRecipe.CraftingBookInfo BOOK = new CraftingRecipe.CraftingBookInfo(CraftingBookCategory.MISC, "");
    private static final SlotDisplay STATION = new SlotDisplay.ItemSlotDisplay(Items.CRAFTING_TABLE);
    private static final int MAX_SIZE = 3;

    static final Codec<Character> SYMBOL = Codec.STRING.comapFlatMap(symbol -> symbol.length() == 1 && symbol.charAt(0) != ' '
        ? DataResult.success(symbol.charAt(0)) : DataResult.error(() -> "Recipe symbol must be one non-space character: '" + symbol + "'"),
        String::valueOf);
    private static final Codec<DoorCraftProduct> PRODUCT = lowercaseEnum(DoorCraftProduct.class);
    private static final Codec<DoorForm> FORM = lowercaseEnum(DoorForm.class);

    private MinecraftDoorRecipes() {
    }

    static ItemStack mint(DoorCraftProduct product) {
        return switch (product.kind()) {
            case PAIR -> MinecraftDoorItems.pairKit(product.form());
            case PERSONAL -> MinecraftDoorItems.door(DoorItemIdentity.newPersonal(product.form()));
            case PUBLIC -> MinecraftDoorItems.door(DoorItemIdentity.newPublic(product.form()));
            case RETURN -> throw new IllegalArgumentException("Return doors cannot be crafted");
        };
    }

    static ItemStack skin(DoorForm form, CraftingInput input) {
        if (input.ingredientCount() != 2) {
            return ItemStack.EMPTY;
        }
        ItemStack source = ItemStack.EMPTY;
        ItemStack target = ItemStack.EMPTY;
        DoorItemIdentity identity = null;
        for (ItemStack item : input.items()) {
            if (item.isEmpty()) {
                continue;
            }
            Optional<DoorItemIdentity> decoded = MinecraftDoorItems.identity(item);
            if (decoded.isPresent()) {
                if (identity != null) {
                    return ItemStack.EMPTY;
                }
                identity = decoded.get();
                source = item;
            } else {
                target = item;
            }
        }
        if (identity == null || identity.form() != form || source.is(target.getItem())
            || formOf(source.getItem()) != form || formOf(target.getItem()) != form || form == DoorForm.TRAPDOOR && !target.is(ItemTags.WOODEN_TRAPDOORS)) {
            return ItemStack.EMPTY;
        }
        return MinecraftDoorItems.door(identity, target.getItem());
    }

    private static <E extends Enum<E>> Codec<E> lowercaseEnum(Class<E> type) {
        return Codec.STRING.comapFlatMap(name -> {
            for (E value : type.getEnumConstants()) {
                if (value.name().toLowerCase(Locale.ROOT).equals(name)) {
                    return DataResult.success(value);
                }
            }
            return DataResult.error(() -> "Unknown " + type.getSimpleName() + " '" + name + "'");
        }, value -> value.name().toLowerCase(Locale.ROOT));
    }

    private static Cell plain(Ingredient ingredient) {
        return new Cell(ingredient, ingredient, false);
    }

    private static Ingredient group(Predicate<Item> member) {
        List<Item> items = new ArrayList<>();
        for (Item item : BuiltInRegistries.ITEM) {
            if (member.test(item)) {
                items.add(item);
            }
        }
        return Ingredient.of(items.stream());
    }

    private static DoorForm formOf(Item item) {
        if (!(item instanceof BlockItem block)) {
            return null;
        }
        if (block.getBlock() instanceof DoorBlock) {
            return DoorForm.DOOR;
        }
        return block.getBlock() instanceof TrapDoorBlock ? DoorForm.TRAPDOOR : null;
    }

    private static ItemStackTemplate preview(DoorCraftProduct product) {
        ItemStack item = mint(product);
        MinecraftItemKeys.mark(item, MinecraftItemKeys.key(item));
        return ItemStackTemplate.fromNonEmptyStack(item);
    }

    // Recipes decode before item components are bound, so the vanilla result starts as a bare item; showResult() puts
    // the real stack in once the recipes are finalized.
    private static ItemStackTemplate placeholder(DoorForm form) {
        return new ItemStackTemplate(form == DoorForm.DOOR ? Items.OAK_DOOR : Items.OAK_TRAPDOOR);
    }

    private static ItemStackTemplate skinPreview(DoorForm form) {
        ItemStack item = new ItemStack(form == DoorForm.DOOR ? Items.OAK_DOOR : Items.OAK_TRAPDOOR);
        item.set(DataComponents.CUSTOM_NAME, Component.literal(form == DoorForm.DOOR ? "Dimensional Door Skin" : "Dimensional Trapdoor Skin"));
        MinecraftItemKeys.mark(item, MinecraftItemKeys.skin(form));
        return ItemStackTemplate.fromNonEmptyStack(item);
    }

    private static Ingredient skinSource(DoorForm form) {
        return group(item -> formOf(item) == form);
    }

    // Recipes decode before the reload binds item tags, so the trapdoor target is a tag holder set from the decoding lookup.
    private static Ingredient skinTarget(DoorForm form, HolderGetter<Item> items) {
        return form == DoorForm.DOOR ? skinSource(form) : Ingredient.of(items.getOrThrow(ItemTags.WOODEN_TRAPDOORS));
    }

    private static SlotDisplay runeDisplay() {
        MinecraftPortalItems items = MinecraftRecipeBook.items();
        return items == null ? new SlotDisplay.ItemSlotDisplay(Items.DARK_PRISMARINE)
            : new SlotDisplay.ItemStackSlotDisplay(ItemStackTemplate.fromNonEmptyStack(items.wormholeRune()));
    }

    public interface DoorRecipe {
        RecipeBookMenu.PostPlaceAction place(MinecraftDoorRecipePlacement.Placement<?> placement);

        boolean enabled(RecipesConfig recipes);
    }

    /** A product grid as written in data: the key holds ordinary ingredients, the rune symbol takes only a Wormhole Rune. */
    record Definition(DoorCraftProduct product, Map<Character, Ingredient> key, List<String> pattern, Optional<Character> rune) {
        static final MapCodec<Definition> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
            PRODUCT.fieldOf("product").forGetter(Definition::product),
            Codec.unboundedMap(SYMBOL, Ingredient.CODEC).fieldOf("key").forGetter(Definition::key),
            Codec.STRING.listOf().fieldOf("pattern").forGetter(Definition::pattern),
            SYMBOL.optionalFieldOf("rune").forGetter(Definition::rune)
        ).apply(instance, Definition::new));

        Grid grid() {
            if (product.kind() == DoorKind.RETURN) {
                throw new IllegalArgumentException("Return doors cannot be crafted");
            }
            if (rune.isPresent() && key.containsKey(rune.get())) {
                throw new IllegalArgumentException("Rune symbol '" + rune.get() + "' must not also be in the key");
            }
            if (pattern.isEmpty() || pattern.size() > MAX_SIZE) {
                throw new IllegalArgumentException("Pattern must have one to three rows");
            }
            int width = pattern.getFirst().length();
            Set<Character> used = new HashSet<>();
            for (String row : pattern) {
                if (row.length() != width || width == 0 || width > MAX_SIZE) {
                    throw new IllegalArgumentException("Pattern rows must share a width of one to three");
                }
                for (int x = 0; x < row.length(); x++) {
                    if (row.charAt(x) != ' ') {
                        used.add(row.charAt(x));
                    }
                }
            }
            Map<Character, Cell> cells = new LinkedHashMap<>();
            key.forEach((symbol, ingredient) -> cells.put(symbol, plain(ingredient)));
            rune.ifPresent(symbol -> cells.put(symbol, new Cell(Ingredient.of(Items.DARK_PRISMARINE), MinecraftDoorItems::isWormholeRune, true)));
            if (!used.equals(cells.keySet())) {
                throw new IllegalArgumentException("Pattern symbols " + used + " do not match the defined symbols " + cells.keySet());
            }
            return new Grid(shrink(pattern), Map.copyOf(cells));
        }

        private static List<String> shrink(List<String> rows) {
            int minX = rows.getFirst().length();
            int maxX = -1;
            int minY = rows.size();
            int maxY = -1;
            for (int y = 0; y < rows.size(); y++) {
                for (int x = 0; x < rows.get(y).length(); x++) {
                    if (rows.get(y).charAt(x) != ' ') {
                        minX = Math.min(minX, x);
                        maxX = Math.max(maxX, x);
                        minY = Math.min(minY, y);
                        maxY = Math.max(maxY, y);
                    }
                }
            }
            if (maxX < 0) {
                throw new IllegalArgumentException("A door recipe cannot be empty");
            }
            List<String> trimmed = new ArrayList<>(maxY - minY + 1);
            for (int y = minY; y <= maxY; y++) {
                trimmed.add(rows.get(y).substring(minX, maxX + 1));
            }
            return List.copyOf(trimmed);
        }
    }

    public static final class ProductRecipe extends ShapedRecipe implements DoorRecipe, MinecraftRecipeBook.Synced {
        static final MapCodec<ProductRecipe> CODEC = Definition.CODEC.flatXmap(ProductRecipe::create, recipe -> DataResult.success(recipe.definition));

        private final Definition definition;
        private final Grid grid;

        private ProductRecipe(Definition definition, Grid grid) {
            super(COMMON, BOOK, grid.pattern(), placeholder(definition.product().form()));
            this.definition = definition;
            this.grid = grid;
        }

        private static DataResult<ProductRecipe> create(Definition definition) {
            try {
                return DataResult.success(new ProductRecipe(definition, definition.grid()));
            } catch (IllegalArgumentException rejected) {
                return DataResult.error(() -> "Invalid dimensional-door recipe: " + rejected.getMessage());
            }
        }

        public DoorCraftProduct product() {
            return definition.product();
        }

        @Override
        public boolean enabled(RecipesConfig recipes) {
            RecipeConfig recipe = recipes == null ? null : recipes.forProduct(definition.product());
            return recipe == null || recipe.enabled;
        }

        @Override
        public void showResult() {
            ((ShapedResultAccess) (Object) this).wormholesResult(preview(definition.product()));
        }

        @Override
        public boolean matches(CraftingInput input, Level level) {
            return MinecraftRecipeBook.permits(level, this) && grid.matches(input);
        }

        @Override
        public ItemStack assemble(CraftingInput input) {
            return mint(definition.product());
        }

        @Override
        public List<RecipeDisplay> display() {
            List<SlotDisplay> slots = new ArrayList<>(getWidth() * getHeight());
            for (String row : grid.rows()) {
                for (int x = 0; x < row.length(); x++) {
                    char symbol = row.charAt(x);
                    slots.add(symbol == ' ' ? SlotDisplay.Empty.INSTANCE : grid.cells().get(symbol).display());
                }
            }
            return List.of(new ShapedCraftingRecipeDisplay(getWidth(), getHeight(), slots,
                new SlotDisplay.ItemStackSlotDisplay(preview(definition.product())), STATION));
        }

        @Override
        public RecipeBookMenu.PostPlaceAction place(MinecraftDoorRecipePlacement.Placement<?> placement) {
            return MinecraftDoorRecipePlacement.shaped(placement, this, grid.placement());
        }
    }

    public static final class SkinRecipe extends ShapelessRecipe implements DoorRecipe, MinecraftRecipeBook.Synced {
        static final MapCodec<SkinRecipe> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
            FORM.fieldOf("form").forGetter(SkinRecipe::form),
            RegistryOps.<Item, SkinRecipe>retrieveGetter(Registries.ITEM)
        ).apply(instance, SkinRecipe::new));

        private final DoorForm form;
        private final Ingredient target;

        private SkinRecipe(DoorForm form, HolderGetter<Item> items) {
            this(form, skinTarget(form, items));
        }

        private SkinRecipe(DoorForm form, Ingredient target) {
            super(COMMON, BOOK, placeholder(form), List.of(skinSource(form), target));
            this.form = form;
            this.target = target;
        }

        public DoorForm form() {
            return form;
        }

        @Override
        public boolean enabled(RecipesConfig recipes) {
            ReskinRecipeConfig recipe = recipes == null ? null : form == DoorForm.DOOR ? recipes.doorSkin : recipes.trapdoorSkin;
            return recipe == null || recipe.enabled;
        }

        @Override
        public void showResult() {
            ((ShapelessResultAccess) (Object) this).wormholesResult(skinPreview(form));
        }

        @Override
        public boolean matches(CraftingInput input, Level level) {
            return MinecraftRecipeBook.permits(level, this) && !skin(form, input).isEmpty();
        }

        @Override
        public ItemStack assemble(CraftingInput input) {
            return skin(form, input);
        }

        @Override
        public List<RecipeDisplay> display() {
            DoorCraftProduct personal = form == DoorForm.DOOR ? DoorCraftProduct.PERSONAL_DOOR : DoorCraftProduct.PERSONAL_TRAPDOOR;
            DoorCraftProduct shared = form == DoorForm.DOOR ? DoorCraftProduct.PUBLIC_DOOR : DoorCraftProduct.PUBLIC_TRAPDOOR;
            SlotDisplay source = new SlotDisplay.Composite(List.of(new SlotDisplay.ItemStackSlotDisplay(preview(personal)),
                new SlotDisplay.ItemStackSlotDisplay(preview(shared))));
            return List.of(new ShapelessCraftingRecipeDisplay(List.of(source, target.display()),
                new SlotDisplay.ItemStackSlotDisplay(skinPreview(form)), STATION));
        }

        @Override
        public RecipeBookMenu.PostPlaceAction place(MinecraftDoorRecipePlacement.Placement<?> placement) {
            return MinecraftDoorRecipePlacement.reskin(placement, this, form);
        }
    }

    record Cell(Ingredient ingredient, Predicate<ItemStack> accepts, boolean rune) {
        SlotDisplay display() {
            return rune ? runeDisplay() : ingredient.display();
        }
    }

    record Grid(List<String> rows, Map<Character, Cell> cells) {
        boolean matches(CraftingInput input) {
            int width = rows.getFirst().length();
            if (input.width() != width || input.height() != rows.size()) {
                return false;
            }
            return matches(input, false) || matches(input, true);
        }

        ShapedRecipePattern pattern() {
            Map<Character, Ingredient> key = new LinkedHashMap<>();
            for (Map.Entry<Character, Cell> cell : cells.entrySet()) {
                key.put(cell.getKey(), cell.getValue().ingredient());
            }
            return ShapedRecipePattern.of(key, rows);
        }

        List<Predicate<ItemStack>> placement() {
            List<Predicate<ItemStack>> slots = new ArrayList<>();
            for (String row : rows) {
                for (int x = 0; x < row.length(); x++) {
                    char symbol = row.charAt(x);
                    if (symbol != ' ') {
                        Cell cell = cells.get(symbol);
                        slots.add(cell.rune() ? cell.accepts() : MinecraftDoorRecipePlacement.plain(cell.accepts()));
                    }
                }
            }
            return List.copyOf(slots);
        }

        private boolean matches(CraftingInput input, boolean mirrored) {
            int width = rows.getFirst().length();
            for (int y = 0; y < rows.size(); y++) {
                for (int x = 0; x < width; x++) {
                    char symbol = rows.get(y).charAt(mirrored ? width - x - 1 : x);
                    ItemStack item = input.getItem(x, y);
                    if (symbol == ' ' ? !item.isEmpty() : item.isEmpty() || !cells.get(symbol).accepts().test(item)) {
                        return false;
                    }
                }
            }
            return true;
        }
    }
}
