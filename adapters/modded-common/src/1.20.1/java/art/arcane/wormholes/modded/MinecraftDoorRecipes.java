package art.arcane.wormholes.modded;

import art.arcane.wormholes.config.toml.RecipeConfig;
import art.arcane.wormholes.config.toml.RecipesConfig;
import art.arcane.wormholes.door.DoorCraftProduct;
import art.arcane.wormholes.door.DoorForm;
import art.arcane.wormholes.door.DoorItemIdentity;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonSyntaxException;
import net.minecraft.core.NonNullList;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.ItemTags;
import net.minecraft.util.GsonHelper;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.TrapDoorBlock;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Stream;

public final class MinecraftDoorRecipes {
    private static final CraftingBookCategory BOOK = CraftingBookCategory.MISC;
    private static final int GRID = 3;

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

    static ItemStack skin(DoorForm form, List<ItemStack> input) {
        int count = 0;
        for (ItemStack item : input) {
            if (!item.isEmpty()) {
                count++;
            }
        }
        if (count != 2) {
            return ItemStack.EMPTY;
        }
        ItemStack source = ItemStack.EMPTY;
        ItemStack target = ItemStack.EMPTY;
        DoorItemIdentity identity = null;
        for (ItemStack item : input) {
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

    /**
     * Reads a shaped grid in the vanilla {@code pattern}/{@code key} form. With runes allowed, the optional {@code rune}
     * symbol names a slot that only takes a Wormhole Rune; it stays out of {@code key} because no plain ingredient can
     * describe the rune's tag.
     */
    static Grid grid(JsonObject json, boolean runes) {
        Map<Character, Cell> cells = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> entry : GsonHelper.getAsJsonObject(json, "key").entrySet()) {
            cells.put(symbol(entry.getKey()), plain(Ingredient.fromJson(entry.getValue(), false)));
        }
        if (runes && json.has("rune")) {
            char rune = symbol(GsonHelper.getAsString(json, "rune"));
            if (cells.containsKey(rune)) {
                throw new JsonSyntaxException("Rune symbol '" + rune + "' must not also be defined in the key");
            }
            cells.put(rune, new Cell(Ingredient.of(Items.DARK_PRISMARINE), MinecraftDoorItems::isWormholeRune, true));
        }
        JsonArray pattern = GsonHelper.getAsJsonArray(json, "pattern");
        if (pattern.isEmpty() || pattern.size() > GRID) {
            throw new JsonSyntaxException("Pattern must have 1 to " + GRID + " rows");
        }
        List<String> rows = new ArrayList<>(pattern.size());
        for (JsonElement row : pattern) {
            String line = GsonHelper.convertToString(row, "pattern row");
            if (line.isEmpty() || line.length() > GRID || !rows.isEmpty() && rows.getFirst().length() != line.length()) {
                throw new JsonSyntaxException("Pattern rows must all be 1 to " + GRID + " wide and the same width");
            }
            rows.add(line);
        }
        Set<Character> unused = new HashSet<>(cells.keySet());
        for (String row : rows) {
            for (int x = 0; x < row.length(); x++) {
                char symbol = row.charAt(x);
                if (symbol != ' ' && !cells.containsKey(symbol)) {
                    throw new JsonSyntaxException("Pattern uses '" + symbol + "' with no ingredient for it");
                }
                unused.remove(symbol);
            }
        }
        if (!unused.isEmpty()) {
            throw new JsonSyntaxException("Key defines symbols the pattern never uses: " + unused);
        }
        return new Grid(trim(rows), Map.copyOf(cells));
    }

    static DoorCraftProduct product(JsonObject json) {
        String name = GsonHelper.getAsString(json, "product");
        for (DoorCraftProduct product : DoorCraftProduct.values()) {
            if (product.name().toLowerCase(Locale.ROOT).equals(name)) {
                return product;
            }
        }
        throw new JsonSyntaxException("Unknown door product " + name);
    }

    static DoorForm form(JsonObject json) {
        String name = GsonHelper.getAsString(json, "form");
        for (DoorForm form : DoorForm.values()) {
            if (form.name().toLowerCase(Locale.ROOT).equals(name)) {
                return form;
            }
        }
        throw new JsonSyntaxException("Unknown door form " + name);
    }

    private static char symbol(String key) {
        if (key.length() != 1 || key.charAt(0) == ' ') {
            throw new JsonSyntaxException("Invalid key symbol '" + key + "': it must be one non-space character");
        }
        return key.charAt(0);
    }

    private static List<String> trim(List<String> rows) {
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
            throw new JsonSyntaxException("A recipe pattern cannot be empty");
        }
        List<String> trimmed = new ArrayList<>(maxY - minY + 1);
        for (int y = minY; y <= maxY; y++) {
            trimmed.add(rows.get(y).substring(minX, maxX + 1));
        }
        return List.copyOf(trimmed);
    }

    private static Ingredient group(String token, Predicate<Item> member) {
        List<Item> items = new ArrayList<>();
        for (Item item : BuiltInRegistries.ITEM) {
            if (member.test(item)) {
                items.add(item);
            }
        }
        if (items.isEmpty()) {
            throw new IllegalArgumentException("Door ingredient group matches no items: " + token);
        }
        return Ingredient.of(items.toArray(new Item[0]));
    }

    private static Cell plain(Ingredient ingredient) {
        return new Cell(ingredient, ingredient, false);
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

    private static ItemStack preview(DoorCraftProduct product) {
        ItemStack item = mint(product);
        String key = MinecraftItemKeys.key(item);
        CompoundTag tag = item.getOrCreateTag();
        for (String name : List.copyOf(tag.getAllKeys())) {
            if (!ItemStack.TAG_DISPLAY.equals(name)) {
                tag.remove(name);
            }
        }
        MinecraftItemKeys.mark(item, key);
        return item;
    }

    private static ItemStack skinPreview(DoorForm form) {
        ItemStack item = new ItemStack(form == DoorForm.DOOR ? Items.OAK_DOOR : Items.OAK_TRAPDOOR);
        item.setHoverName(Component.literal(form == DoorForm.DOOR ? "Dimensional Door Skin" : "Dimensional Trapdoor Skin"));
        MinecraftItemKeys.mark(item, MinecraftItemKeys.skin(form));
        return item;
    }

    private static Ingredient skinSource(DoorForm form) {
        DoorCraftProduct personal = form == DoorForm.DOOR ? DoorCraftProduct.PERSONAL_DOOR : DoorCraftProduct.PERSONAL_TRAPDOOR;
        DoorCraftProduct shared = form == DoorForm.DOOR ? DoorCraftProduct.PUBLIC_DOOR : DoorCraftProduct.PUBLIC_TRAPDOOR;
        Stream<ItemStack> previews = Stream.of(preview(personal), preview(shared));
        Stream<ItemStack> members = Stream.of(group(form.name(), item -> formOf(item) == form).getItems());
        return Ingredient.of(Stream.concat(previews, members));
    }

    // Recipes load before the reload binds tags, so the trapdoor tag has to stay a lazy tag ingredient here.
    private static Ingredient skinTarget(DoorForm form) {
        return form == DoorForm.DOOR ? group(form.name(), item -> formOf(item) == form) : Ingredient.of(ItemTags.WOODEN_TRAPDOORS);
    }

    public interface DoorRecipe {
        boolean enabled(RecipesConfig recipes);

        void place(MinecraftDoorRecipePlacement.Placement<?> placement);
    }

    static final class ProductRecipe extends ShapedRecipe implements DoorRecipe, MinecraftRecipeBook.Synced {
        private final DoorCraftProduct product;
        private final Grid grid;

        ProductRecipe(ResourceLocation id, DoorCraftProduct product, Grid grid) {
            super(id, "", BOOK, grid.width(), grid.rows().size(), grid.ingredients(), preview(product));
            this.product = product;
            this.grid = grid;
        }

        @Override
        public boolean matches(CraftingContainer input, Level level) {
            return grid.matches(input) && MinecraftRecipeBook.permits(level, this);
        }

        @Override
        public ItemStack assemble(CraftingContainer input, RegistryAccess registries) {
            return mint(product);
        }

        @Override
        public RecipeSerializer<?> getSerializer() {
            return MinecraftRecipeSerializers.DOOR;
        }

        @Override
        public boolean enabled(RecipesConfig recipes) {
            RecipeConfig recipe = recipes.forProduct(product);
            return recipe != null && recipe.enabled;
        }

        @Override
        public void place(MinecraftDoorRecipePlacement.Placement<?> placement) {
            MinecraftDoorRecipePlacement.shaped(placement, this, grid.placement());
        }

        @Override
        public Recipe<?> clientForm(MinecraftPortalItems items) {
            NonNullList<Ingredient> shown = grid.ingredients();
            Ingredient rune = Ingredient.of(items.wormholeRune());
            int index = 0;
            for (String row : grid.rows()) {
                for (int x = 0; x < row.length(); x++, index++) {
                    Cell cell = grid.cells().get(row.charAt(x));
                    if (cell != null && cell.exact()) {
                        shown.set(index, rune);
                    }
                }
            }
            return new ShapedRecipe(getId(), "", BOOK, getWidth(), getHeight(), shown, preview(product), true);
        }
    }

    static final class SkinRecipe extends ShapelessRecipe implements DoorRecipe, MinecraftRecipeBook.Synced {
        private final DoorForm form;

        SkinRecipe(ResourceLocation id, DoorForm form) {
            super(id, "", BOOK, skinPreview(form), NonNullList.of(Ingredient.EMPTY, skinSource(form), skinTarget(form)));
            this.form = form;
        }

        @Override
        public boolean matches(CraftingContainer input, Level level) {
            return !skin(form, input.getItems()).isEmpty() && MinecraftRecipeBook.permits(level, this);
        }

        @Override
        public ItemStack assemble(CraftingContainer input, RegistryAccess registries) {
            return skin(form, input.getItems());
        }

        @Override
        public RecipeSerializer<?> getSerializer() {
            return MinecraftRecipeSerializers.DOOR_SKIN;
        }

        @Override
        public boolean enabled(RecipesConfig recipes) {
            return form == DoorForm.DOOR ? recipes.doorSkin == null || recipes.doorSkin.enabled
                : recipes.trapdoorSkin == null || recipes.trapdoorSkin.enabled;
        }

        @Override
        public void place(MinecraftDoorRecipePlacement.Placement<?> placement) {
            MinecraftDoorRecipePlacement.reskin(placement, this, form);
        }

        @Override
        public Recipe<?> clientForm(MinecraftPortalItems items) {
            return new ShapelessRecipe(getId(), "", BOOK, skinPreview(form), getIngredients());
        }
    }

    record Cell(Ingredient ingredient, Predicate<ItemStack> accepts, boolean exact) {
    }

    record Grid(List<String> rows, Map<Character, Cell> cells) {
        int width() {
            return rows.getFirst().length();
        }

        boolean matches(CraftingContainer input) {
            int width = width();
            int height = rows.size();
            for (int offsetX = 0; offsetX <= input.getWidth() - width; offsetX++) {
                for (int offsetY = 0; offsetY <= input.getHeight() - height; offsetY++) {
                    if (matches(input, offsetX, offsetY, false) || matches(input, offsetX, offsetY, true)) {
                        return true;
                    }
                }
            }
            return false;
        }

        NonNullList<Ingredient> ingredients() {
            NonNullList<Ingredient> ingredients = NonNullList.withSize(width() * rows.size(), Ingredient.EMPTY);
            int index = 0;
            for (String row : rows) {
                for (int x = 0; x < row.length(); x++) {
                    char symbol = row.charAt(x);
                    if (symbol != ' ') {
                        ingredients.set(index, cells.get(symbol).ingredient());
                    }
                    index++;
                }
            }
            return ingredients;
        }

        // One entry per pattern cell in row order; null marks an empty cell.
        List<Predicate<ItemStack>> placement() {
            List<Predicate<ItemStack>> slots = new ArrayList<>();
            for (String row : rows) {
                for (int x = 0; x < row.length(); x++) {
                    char symbol = row.charAt(x);
                    if (symbol == ' ') {
                        slots.add(null);
                    } else {
                        Cell cell = cells.get(symbol);
                        slots.add(cell.exact() ? cell.accepts() : MinecraftDoorRecipePlacement.plain(cell.accepts()));
                    }
                }
            }
            return Collections.unmodifiableList(slots);
        }

        private boolean matches(CraftingContainer input, int offsetX, int offsetY, boolean mirrored) {
            int width = width();
            int height = rows.size();
            for (int y = 0; y < input.getHeight(); y++) {
                for (int x = 0; x < input.getWidth(); x++) {
                    int localX = x - offsetX;
                    int localY = y - offsetY;
                    char symbol = ' ';
                    if (localX >= 0 && localY >= 0 && localX < width && localY < height) {
                        symbol = rows.get(localY).charAt(mirrored ? width - localX - 1 : localX);
                    }
                    ItemStack item = input.getItem(x + y * input.getWidth());
                    if (symbol == ' ' ? !item.isEmpty() : item.isEmpty() || !cells.get(symbol).accepts().test(item)) {
                        return false;
                    }
                }
            }
            return true;
        }
    }
}
