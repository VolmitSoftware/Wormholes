package art.arcane.wormholes.modded;

import art.arcane.volmlib.util.localization.LinesKey;
import art.arcane.volmlib.util.localization.MessageArgs;
import art.arcane.wormholes.door.DoorAccessPolicy;
import art.arcane.wormholes.door.DoorCraftProduct;
import art.arcane.wormholes.door.DoorForm;
import art.arcane.wormholes.door.DoorItemIdentity;
import art.arcane.wormholes.door.DoorKind;
import art.arcane.wormholes.door.DoorRecipeSpec;
import art.arcane.wormholes.localization.WormholesMessageRenderer;
import art.arcane.wormholes.localization.WormholesMessages;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundPlaceGhostRecipePacket;
import net.minecraft.network.protocol.game.ClientboundRecipePacket;
import net.minecraft.network.protocol.game.ClientboundUpdateRecipesPacket;
import net.minecraft.network.protocol.game.ServerboundPlaceRecipePacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.RecipeBookMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import java.util.stream.Stream;

public final class MinecraftRecipeBookGameTest {
    private static final String NAME = "recipe-book";
    private static final String ITEMS_NODE = "wormholes.admin.items";
    private static final String TEST_LOCALE = "de_DE";
    private static final String TEST_WAND_NAME = "Testwand";
    private static final ResourceLocation WAND = new ResourceLocation("wormholes", "portal_wand");
    private static final String OVERRIDE_PACK = "wormholes_recipe_override";

    private final GameTestHelper helper;
    private final WormholesModRuntime runtime;
    private final MinecraftServer server;
    private final ServerLevel level;
    private final UUID playerId = UUIDUtil.createOfflinePlayerUUID(NAME);
    private final BlockPos table;
    private boolean permitted = true;
    private AutoCloseable permissions;
    private MinecraftGameTestPlayer connection;
    private ServerPlayer player;
    private CompletableFuture<Void> persisted;
    private CompletableFuture<Void> reload;
    private ItemStack resentWand = ItemStack.EMPTY;
    private Path overridePack;
    private List<String> originalPacks;
    private RecipeManager loadedRecipes;
    private String originalLanguage;
    private Path languageFile;
    private String originalLanguageFile;
    private boolean cleaned;

    private MinecraftRecipeBookGameTest(GameTestHelper helper) {
        this.helper = helper;
        runtime = WormholesGameTests.RUNTIME;
        server = runtime.server();
        level = helper.getLevel();
        table = helper.absolutePos(new BlockPos(2, 2, 2));
    }

    public static void run(GameTestHelper helper) {
        MinecraftRecipeBookGameTest test = new MinecraftRecipeBookGameTest(helper);
        try {
            test.start();
        } catch (RuntimeException failure) {
            test.cleanup();
            throw failure;
        }
    }

    private void start() {
        RuntimeBaselineEnvironment.cleanupOnTeardown(this::cleanup);
        permissions = runtime.access().register((actor, node) -> !actor.getUUID().equals(playerId) ? MinecraftAccessService.Decision.UNSET
            : node.equals(ITEMS_NODE) ? MinecraftAccessService.Decision.ALLOW
            : !node.equals(DoorAccessPolicy.CRAFT_NODE) ? MinecraftAccessService.Decision.UNSET
            : permitted ? MinecraftAccessService.Decision.ALLOW : MinecraftAccessService.Decision.DENY);
        for (DoorCraftProduct product : DoorCraftProduct.values()) {
            Recipe<?> holder = registered(key(product));
            helper.assertTrue(holder instanceof MinecraftDoorRecipes.DoorRecipe && serializer(holder).equals(new ResourceLocation("wormholes", "door")),
                "Door recipe did not load from data as wormholes:door: " + holder.getId());
        }
        for (DoorForm form : DoorForm.values()) {
            helper.assertTrue(serializer(registered(skinKey(form))).equals(new ResourceLocation("wormholes", "door_skin")),
                "Skin recipe did not load from data as wormholes:door_skin: " + form);
        }
        for (ResourceLocation key : doorKeys()) {
            Recipe<?> holder = registered(key);
            helper.assertTrue(!holder.isSpecial() && !holder.isIncomplete(),
                "Door recipe is hidden from the recipe book: " + key);
            helper.assertTrue(displays(key).size() == 1, "Door recipe has no recipe-book display: " + key);
        }
        helper.assertTrue(runtime.recipeBook().doorRecipes().size() == doorKeys().size(),
            "Enabled door recipes were not all registered");
        Recipe<?> wand = registered(WAND);
        helper.assertTrue(wand instanceof MinecraftWandRecipe && serializer(wand).equals(new ResourceLocation("wormholes", "wand"))
            && !wand.isSpecial() && displays(WAND).size() == 1, "Portal Wand recipe is not a data-loaded recipe-book recipe");
        helper.assertTrue(runtime.recipeBook().sharedRecipes().contains(wand), "Portal Wand recipe is not shared with every player");
        assertVanillaClientRecipes();
        level.setBlockAndUpdate(table, Blocks.CRAFTING_TABLE.defaultBlockState());
        connection = MinecraftGameTestPlayer.connect(runtime, level, NAME);
        player = connection.player();
        player.setPos(table.getX() + 0.5, table.getY(), table.getZ() + 1.5);
        assertBook(allKeys(), List.of());
        Set<ResourceLocation> added = addedDisplays(connection.drainPackets());
        for (ResourceLocation key : allKeys()) {
            helper.assertTrue(added.containsAll(displays(key)), "Join did not send the recipe to the client book: " + key);
        }
        autofillWand(openTable());
        assertWandIsNoBlazeRod();
        for (DoorCraftProduct product : DoorCraftProduct.values()) {
            autofillProduct(product);
        }
        autofillMaximum();
        for (DoorForm form : DoorForm.values()) {
            autofillSkin(form, openTable());
            autofillSkin(form, player.inventoryMenu);
        }
        rejectMissingRune();
        rejectOversizedInventoryPlacement();
        disableDoorsKeepsWand();
        LoggerFactory.getLogger("WormholesGameTest").info("WORMHOLES_GAME_TEST_PASS recipe_book_runtime registered unlocked autofill_wand autofill_products autofill_maximum autofill_skins ghost_missing_rune doors_disabled_wand_kept");
        permitted = false;
        command("wormholes reload");
        helper.startSequence()
            .thenWaitUntil(() -> assertBook(List.of(WAND), doorKeys()))
            .thenIdle(20)
            .thenExecute(this::assertRevoked)
            .thenExecute(() -> {
                permitted = true;
                runtime.configuration().settings().getRecipes().pairKit.enabled = false;
                persisted = runtime.configuration().persist();
            })
            .thenWaitUntil(() -> helper.assertTrue(persisted.isDone(), "Disabled recipe setting was not saved"))
            .thenExecute(() -> {
                persisted.join();
                command("wormholes reload");
            })
            .thenWaitUntil(() -> helper.assertTrue(!player.getRecipeBook().contains(key(DoorCraftProduct.PAIR_KIT)),
                "Disabled pair kit recipe stayed in the recipe book"))
            .thenIdle(20)
            .thenExecute(this::assertDisabled)
            .thenExecute(() -> {
                runtime.configuration().settings().getRecipes().pairKit.enabled = true;
                persisted = runtime.configuration().persist();
            })
            .thenWaitUntil(() -> helper.assertTrue(persisted.isDone(), "Enabled recipe setting was not saved"))
            .thenExecute(() -> {
                persisted.join();
                command("wormholes reload");
            })
            .thenWaitUntil(() -> helper.assertTrue(player.getRecipeBook().contains(key(DoorCraftProduct.PAIR_KIT)),
                "Re-enabled pair kit recipe was not granted again"))
            .thenIdle(20)
            .thenExecute(() -> {
                assertBook(allKeys(), List.of());
                helper.assertTrue(addedDisplays(connection.drainPackets()).containsAll(displays(key(DoorCraftProduct.PAIR_KIT))),
                    "Re-enabled pair kit recipe was not sent to the client book");
                loadedRecipes = server.getRecipeManager();
                command("reload");
            })
            .thenWaitUntil(() -> helper.assertTrue(server.getRecipeManager() != loadedRecipes, "Datapack reload did not finish"))
            .thenExecute(() -> {
                for (ResourceLocation key : doorKeys()) {
                    helper.assertTrue(registered(key) instanceof MinecraftDoorRecipes.DoorRecipe && displays(key).size() == 1,
                        "Datapack reload dropped the door recipe: " + key);
                }
                helper.assertTrue(displays(WAND).size() == 1, "Datapack reload dropped the Portal Wand recipe");
                assertBook(allKeys(), List.of());
                Set<ResourceLocation> resent = addedDisplays(connection.drainPackets());
                for (ResourceLocation key : allKeys()) {
                    helper.assertTrue(resent.containsAll(displays(key)), "Datapack reload did not resend the recipe: " + key);
                }
                autofillProduct(DoorCraftProduct.PERSONAL_TRAPDOOR);
                autofillWand(openTable());
                LoggerFactory.getLogger("WormholesGameTest").info("WORMHOLES_GAME_TEST_PASS recipe_book_runtime permission_resync disabled_unlisted reenabled_unlocked datapack_reload");
                reload = enableOverridePack();
            })
            .thenWaitUntil(() -> helper.assertTrue(reload.isDone(), "Override datapack did not load"))
            .thenExecute(() -> {
                reload.join();
                assertOverridden();
                reload = disableOverridePack();
            })
            .thenWaitUntil(() -> helper.assertTrue(reload.isDone(), "Override datapack was not unloaded"))
            .thenExecute(() -> {
                reload.join();
                assertShippedRecipes();
                LoggerFactory.getLogger("WormholesGameTest").info("WORMHOLES_GAME_TEST_PASS recipe_book_runtime datapack_override datapack_remove datapack_restore");
                originalLanguage = runtime.configuration().settings().getLanguage();
                installTestLanguage();
                persisted = runtime.configuration().setLanguage(TEST_LOCALE);
            })
            .thenWaitUntil(() -> helper.assertTrue(persisted.isDone(), "Test language setting was not saved"))
            .thenExecute(() -> {
                persisted.join();
                connection.drainPackets();
                command("wormholes reload");
            })
            .thenWaitUntil(() -> helper.assertTrue(TEST_WAND_NAME.equals(wandResult().getHoverName().getString()),
                "Language reload did not rebuild the Portal Wand recipe result"))
            .thenWaitUntil(() -> {
                for (Object packet : connection.drainPackets()) {
                    if (packet instanceof ClientboundUpdateRecipesPacket update) {
                        for (Recipe<?> recipe : update.getRecipes()) {
                            ItemStack result = recipe.getResultItem(server.registryAccess());
                            if (recipe.getId().equals(WAND) && MinecraftPortalTools.isWand(result)) {
                                resentWand = result.copy();
                            }
                        }
                    }
                }
                helper.assertTrue(TEST_WAND_NAME.equals(resentWand.getHoverName().getString()),
                    "Language reload did not resend the localized Portal Wand to the client recipe book");
            })
            .thenExecute(() -> {
                ItemStack localized = autofillWand(openTable());
                helper.assertTrue(TEST_WAND_NAME.equals(localized.getHoverName().getString()), "The /wormholes wand item ignored the server language");
                persisted = runtime.configuration().setLanguage(originalLanguage);
            })
            .thenWaitUntil(() -> helper.assertTrue(persisted.isDone(), "Original language setting was not saved"))
            .thenExecute(() -> {
                persisted.join();
                command("wormholes reload");
            })
            .thenWaitUntil(() -> helper.assertTrue(!TEST_WAND_NAME.equals(wandResult().getHoverName().getString()),
                "Restoring the language did not rebuild the Portal Wand recipe result"))
            .thenExecute(() -> {
                restoreTestLanguage();
                autofillWand(openTable());
                LoggerFactory.getLogger("WormholesGameTest").info("WORMHOLES_GAME_TEST_PASS recipe_book_runtime bukkit_tool_items language_rebuild command_wand_matches_recipe");
                cleanup();
            })
            .thenSucceed();
    }

    private void autofillProduct(DoorCraftProduct product) {
        clearInventory();
        DoorRecipeSpec spec = product.defaultSpec();
        give(ingredients(spec, 1));
        give(List.of(new ItemStack(Items.DARK_PRISMARINE, 4), MinecraftDoorItems.door(DoorItemIdentity.newPersonal(product.form()))));
        CraftingMenu menu = openTable();
        place(menu, key(product), false);
        helper.assertTrue(gridCount(menu, MinecraftDoorItems::isWormholeRune) == symbolCount(spec, "#wormhole-rune"),
            "Autofill did not move the exact Wormhole Runes for " + product);
        helper.assertTrue(gridCount(menu, item -> item.is(Items.DARK_PRISMARINE) && !MinecraftDoorItems.isWormholeRune(item)) == 0,
            "Autofill used ordinary dark prismarine as a Wormhole Rune for " + product);
        helper.assertTrue(gridCount(menu, item -> MinecraftDoorItems.identity(item).isPresent()) == 0,
            "Autofill consumed a bound dimensional door as a plain ingredient for " + product);
        ItemStack autofilled = take(menu);
        helper.assertTrue(gridCount(menu, item -> !item.isEmpty()) == 0, "Autofilled craft did not consume exactly one recipe for " + product);
        helper.assertTrue(inventoryCount(item -> item.is(Items.DARK_PRISMARINE) && !MinecraftDoorItems.isWormholeRune(item)) == 4
            && inventoryCount(item -> MinecraftDoorItems.identity(item).isPresent()) == 1, "Autofill touched decoy items for " + product);
        fill(menu, spec);
        ItemStack manual = result(menu).getItem().copy();
        clearGrid(menu);
        assertSameProduct(product, autofilled, manual);
        player.closeContainer();
    }

    private ItemStack autofillWand(CraftingMenu menu) {
        clearInventory();
        playerCommand("wormholes wand true");
        ItemStack commanded = only(MinecraftPortalTools::isWand);
        assertBukkitTool(commanded, Items.BLAZE_ROD, WormholesMessages.ITEM_PORTAL_WAND);
        assertBukkitTool(only(MinecraftDoorItems::isWormholeRune), Items.DARK_PRISMARINE, WormholesMessages.ITEM_WORMHOLE_RUNE);
        clearInventory();
        give(List.of(new ItemStack(Items.GLOWSTONE_DUST, 3), new ItemStack(Items.BLAZE_ROD), commanded));
        place(menu, WAND, false);
        helper.assertTrue(gridCount(menu, item -> item.is(Items.GLOWSTONE_DUST)) == 3
            && gridCount(menu, item -> item.is(Items.BLAZE_ROD) && !MinecraftPortalTools.isWand(item)) == 1
            && gridCount(menu, MinecraftPortalTools::isWand) == 0, "Autofill did not place the Portal Wand ingredients");
        ItemStack autofilled = take(menu);
        helper.assertTrue(MinecraftPortalTools.isWand(autofilled) && ItemStack.isSameItemSameTags(autofilled, commanded),
            "Autofilled Portal Wand differs from the /wormholes wand item");
        helper.assertTrue(ItemStack.isSameItemSameTags(autofilled, wandResult()), "Autofilled Portal Wand differs from the recipe-book result");
        helper.assertTrue(gridCount(menu, item -> !item.isEmpty()) == 0 && inventoryCount(MinecraftPortalTools::isWand) == 1,
            "Portal Wand autofill consumed the wrong items");
        inputs(menu).get(0).set(new ItemStack(Items.GLOWSTONE_DUST));
        inputs(menu).get(2).set(new ItemStack(Items.GLOWSTONE_DUST));
        inputs(menu).get(4).set(new ItemStack(Items.BLAZE_ROD));
        inputs(menu).get(7).set(new ItemStack(Items.GLOWSTONE_DUST));
        ItemStack manual = result(menu).getItem().copy();
        clearGrid(menu);
        helper.assertTrue(ItemStack.isSameItemSameTags(autofilled, manual), "Autofilled Portal Wand differs from manual crafting");
        player.closeContainer();
        return autofilled;
    }

    private void assertBukkitTool(ItemStack item, Item material, LinesKey name) {
        String legacy = WormholesMessageRenderer.legacyLines(runtime.localization().snapshot(null).resolve(name, MessageArgs.empty())).getFirst();
        Enchantment infinity = Enchantments.INFINITY_ARROWS;
        helper.assertTrue(item.is(material) && item.getCount() == 1, "Wormholes tool has the wrong item: " + item);
        helper.assertTrue(item.hasCustomHoverName() && Component.Serializer.toJsonTree(MinecraftLegacyText.component(legacy))
                .equals(Component.Serializer.toJsonTree(item.getHoverName())),
            "Wormholes tool name differs from the server language: " + item.getHoverName());
        CompoundTag tag = item.getTag();
        int hidden = tag == null ? 0 : tag.getInt("HideFlags");
        // 1.20.1 has no glint override component, so only the visible enchantment list is checked.
        helper.assertTrue(EnchantmentHelper.getEnchantments(item).size() == 1 && EnchantmentHelper.getItemEnchantmentLevel(infinity, item) == 1
            && (hidden & ItemStack.TooltipPart.ENCHANTMENTS.getMask()) == 0, "Wormholes tool does not carry a visible Infinity enchantment: " + item);
        CompoundTag display = item.getTagElement(ItemStack.TAG_DISPLAY);
        helper.assertTrue(display == null || display.getList(ItemStack.TAG_LORE, Tag.TAG_STRING).isEmpty(), "Wormholes tool has lore: " + item);
        List<String> tooltip = new ArrayList<>(2);
        for (Component line : item.getTooltipLines(player, TooltipFlag.NORMAL)) {
            tooltip.add(line.getString());
        }
        helper.assertTrue(tooltip.equals(List.of(item.getHoverName().getString(), infinity.getFullname(1).getString())),
            "Wormholes tool tooltip differs from the Bukkit item: " + tooltip);
    }

    private ItemStack wandResult() {
        List<ItemStack> results = new ArrayList<>(1);
        server.getRecipeManager().byKey(WAND).ifPresent(recipe -> {
            ItemStack result = recipe.getResultItem(server.registryAccess());
            if (!result.isEmpty()) {
                results.add(result.copy());
            }
        });
        helper.assertTrue(results.size() == 1, "Portal Wand recipe has no item result");
        return results.getFirst();
    }

    private ItemStack only(Predicate<ItemStack> filter) {
        ItemStack found = ItemStack.EMPTY;
        for (ItemStack item : player.getInventory().items) {
            if (!item.isEmpty() && filter.test(item)) {
                helper.assertTrue(found.isEmpty(), "The /wormholes wand command gave duplicate items");
                found = item.copy();
            }
        }
        helper.assertTrue(!found.isEmpty(), "The /wormholes wand command did not give the expected item");
        return found;
    }

    private void installTestLanguage() {
        languageFile = server.getServerDirectory().toPath().resolve("config/wormholes/languages/" + TEST_LOCALE + ".toml");
        try {
            originalLanguageFile = Files.exists(languageFile) ? Files.readString(languageFile) : null;
            Files.createDirectories(languageFile.getParent());
            Files.writeString(languageFile, "[item]\nportal_wand = [\"&b&l" + TEST_WAND_NAME + "&r\"]\n");
        } catch (IOException failure) {
            throw new UncheckedIOException("Could not write the test language file", failure);
        }
    }

    private void restoreTestLanguage() {
        if (languageFile == null) {
            return;
        }
        try {
            if (originalLanguageFile == null) {
                Files.deleteIfExists(languageFile);
            } else {
                Files.writeString(languageFile, originalLanguageFile);
            }
        } catch (IOException failure) {
            throw new UncheckedIOException("Could not restore the test language file", failure);
        }
        languageFile = null;
    }

    private Map<ResourceLocation, Recipe<?>> clientRecipes() {
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            new ClientboundUpdateRecipesPacket(server.getRecipeManager().getRecipes()).write(buffer);
            Map<ResourceLocation, Recipe<?>> received = new HashMap<>();
            for (Recipe<?> recipe : new ClientboundUpdateRecipesPacket(buffer).getRecipes()) {
                received.put(recipe.getId(), recipe);
            }
            return received;
        } finally {
            buffer.release();
        }
    }

    private void assertVanillaClientRecipes() {
        Map<ResourceLocation, Recipe<?>> received = clientRecipes();
        for (ResourceLocation key : allKeys()) {
            Recipe<?> recipe = received.get(key);
            helper.assertTrue(recipe != null && "minecraft".equals(serializer(recipe).getNamespace()),
                "Recipe did not reach clients as a vanilla crafting recipe: " + key);
        }
        helper.assertTrue(MinecraftPortalTools.isWand(received.get(WAND).getResultItem(server.registryAccess())),
            "Client copy of the Portal Wand recipe does not show the wand");
        boolean rune = false;
        for (Ingredient ingredient : received.get(key(DoorCraftProduct.PAIR_KIT)).getIngredients()) {
            for (ItemStack item : ingredient.getItems()) {
                rune |= MinecraftDoorItems.isWormholeRune(item);
            }
        }
        helper.assertTrue(rune, "Client copy of the pair kit recipe does not show the Wormhole Rune");
        assertItemKey(received.get(WAND).getResultItem(server.registryAccess()), "portal_wand");
        assertItemKey(MinecraftPortalItems.of(runtime).wormholeRune(), "wormhole_rune");
        for (DoorCraftProduct product : DoorCraftProduct.values()) {
            assertItemKey(received.get(key(product)).getResultItem(server.registryAccess()), itemKey(product));
            assertItemKey(MinecraftDoorRecipes.mint(product), itemKey(product));
        }
        for (DoorForm form : DoorForm.values()) {
            assertItemKey(received.get(skinKey(form)).getResultItem(server.registryAccess()), form == DoorForm.DOOR ? "door_skin" : "trapdoor_skin");
        }
    }

    private void assertItemKey(ItemStack item, String expected) {
        String actual = MinecraftItemKeys.key(item);
        helper.assertTrue(expected.equals(actual), "Recipe viewers would list " + item + " as " + actual + " instead of " + expected);
    }

    // Recipe viewers list one entry per Wormholes item key; previews and live stacks of an item must share it.
    private static String itemKey(DoorCraftProduct product) {
        return switch (product) {
            case PAIR_KIT -> "door_pair_kit";
            case PERSONAL_DOOR -> "personal_door";
            case PUBLIC_DOOR -> "public_door";
            case TRAPDOOR_PAIR_KIT -> "trapdoor_pair_kit";
            case PERSONAL_TRAPDOOR -> "personal_trapdoor";
            case PUBLIC_TRAPDOOR -> "public_trapdoor";
        };
    }

    private void assertWandIsNoBlazeRod() {
        CraftingMenu menu = openTable();
        inputs(menu).get(4).set(new ItemStack(Items.BLAZE_ROD));
        helper.assertTrue(result(menu).getItem().is(Items.BLAZE_POWDER), "A plain blaze rod no longer crafts blaze powder");
        inputs(menu).get(4).set(MinecraftPortalItems.of(runtime).wand());
        helper.assertTrue(result(menu).getItem().isEmpty(), "The Portal Wand was crafted as a blaze rod");
        clearGrid(menu);
        player.closeContainer();
    }

    private CompletableFuture<Void> enableOverridePack() {
        overridePack = server.getWorldPath(LevelResource.DATAPACK_DIR).resolve(OVERRIDE_PACK);
        Path recipes = overridePack.resolve("data/wormholes/recipes");
        try {
            Files.createDirectories(recipes);
            Files.writeString(overridePack.resolve("pack.mcmeta"), "{\"pack\": {\"pack_format\": 15, \"description\": \"Recipe override\"}}");
            Files.writeString(recipes.resolve(key(DoorCraftProduct.PERSONAL_DOOR).getPath() + ".json"), """
                {"type": "wormholes:door", "product": "personal_door", "pattern": ["RD"], "key": {"D": {"tag": "minecraft:doors"}}, "rune": "R"}
                """);
            // Each loader skips a recipe whose own load condition is false; the body would otherwise load as a one-rune door.
            Files.writeString(recipes.resolve(key(DoorCraftProduct.PUBLIC_DOOR).getPath() + ".json"), """
                {
                  "conditions": [{"type": "forge:false"}],
                  "fabric:load_conditions": [{"condition": "fabric:all_mods_loaded", "values": ["wormholes_absent_mod"]}],
                  "type": "wormholes:door", "product": "public_door", "pattern": ["R"], "key": {}, "rune": "R"
                }
                """);
        } catch (IOException failure) {
            throw new UncheckedIOException("Could not write the recipe override datapack", failure);
        }
        PackRepository packs = server.getPackRepository();
        originalPacks = List.copyOf(packs.getSelectedIds());
        packs.reload();
        List<String> selected = new ArrayList<>(originalPacks);
        selected.add("file/" + OVERRIDE_PACK);
        return server.reloadResources(selected);
    }

    private CompletableFuture<Void> disableOverridePack() {
        deleteOverridePack();
        server.getPackRepository().reload();
        return server.reloadResources(originalPacks);
    }

    private void deleteOverridePack() {
        try (Stream<Path> files = Files.walk(overridePack)) {
            for (Path file : files.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(file);
            }
        } catch (IOException failure) {
            throw new UncheckedIOException("Could not delete the recipe override datapack", failure);
        }
        overridePack = null;
    }

    private void assertOverridden() {
        helper.assertTrue(registered(key(DoorCraftProduct.PERSONAL_DOOR)) instanceof ShapedRecipe shaped
            && shaped.getWidth() == 2 && shaped.getHeight() == 1, "The datapack did not replace the personal door pattern");
        helper.assertTrue(server.getRecipeManager().byKey(key(DoorCraftProduct.PUBLIC_DOOR)).isEmpty(),
            "The datapack load condition did not remove the public door recipe");
        helper.assertTrue(runtime.recipeBook().doorRecipes().size() == doorKeys().size() - 1, "The removed public door recipe is still offered");
        Map<ResourceLocation, Recipe<?>> sent = clientRecipes();
        helper.assertTrue(sent.get(key(DoorCraftProduct.PERSONAL_DOOR)) instanceof ShapedRecipe client && client.getWidth() == 2
            && !sent.containsKey(key(DoorCraftProduct.PUBLIC_DOOR)), "Clients did not receive the overriding door recipes");
        CraftingMenu menu = openTable();
        inputs(menu).get(0).set(MinecraftPortalItems.of(runtime).wormholeRune());
        inputs(menu).get(1).set(new ItemStack(Items.OAK_DOOR));
        ItemStack crafted = result(menu).getItem().copy();
        clearGrid(menu);
        helper.assertTrue(MinecraftDoorItems.identity(crafted)
                .filter(identity -> identity.kind() == DoorKind.PERSONAL && identity.form() == DoorForm.DOOR).isPresent(),
            "The overriding personal door recipe did not mint a personal door");
        fill(menu, DoorCraftProduct.PERSONAL_DOOR.defaultSpec());
        helper.assertTrue(result(menu).getItem().isEmpty(), "The shipped personal door pattern still crafted under the override");
        clearGrid(menu);
        player.closeContainer();
    }

    private void assertShippedRecipes() {
        helper.assertTrue(registered(key(DoorCraftProduct.PUBLIC_DOOR)) instanceof MinecraftDoorRecipes.DoorRecipe
            && registered(key(DoorCraftProduct.PERSONAL_DOOR)) instanceof ShapedRecipe shaped && shaped.getWidth() == 3,
            "Unloading the override datapack did not restore the shipped door recipes");
        CraftingMenu menu = openTable();
        fill(menu, DoorCraftProduct.PUBLIC_DOOR.defaultSpec());
        helper.assertTrue(MinecraftDoorItems.identity(result(menu).getItem()).filter(identity -> identity.kind() == DoorKind.PUBLIC).isPresent(),
            "The restored public door recipe did not craft");
        clearGrid(menu);
        player.closeContainer();
    }

    private void disableDoorsKeepsWand() {
        runtime.configuration().settings().getMain().dimensionalDoorsEnabled = false;
        try {
            runtime.recipeBook().refresh();
            helper.assertTrue(runtime.recipeBook().doorRecipes().isEmpty() && displays(WAND).size() == 1,
                "Disabling Dimensional Doors did not leave only the Portal Wand recipe");
            Set<ResourceLocation> defined = definedRecipes(connection.drainPackets());
            for (ResourceLocation key : doorKeys()) {
                helper.assertTrue(registered(key) instanceof MinecraftDoorRecipes.DoorRecipe && !defined.contains(key),
                    "Disabled Dimensional Doors still sent the recipe " + key);
            }
            assertBook(List.of(WAND), doorKeys());
            CraftingMenu menu = openTable();
            fill(menu, DoorCraftProduct.PERSONAL_DOOR.defaultSpec());
            helper.assertTrue(result(menu).getItem().isEmpty(), "Disabled Dimensional Doors still crafted a personal door");
            clearGrid(menu);
            player.closeContainer();
        } finally {
            runtime.configuration().settings().getMain().dimensionalDoorsEnabled = true;
            runtime.recipeBook().refresh();
        }
        assertBook(allKeys(), List.of());
        connection.drainPackets();
    }

    private void autofillMaximum() {
        clearInventory();
        DoorRecipeSpec spec = DoorCraftProduct.PAIR_KIT.defaultSpec();
        give(ingredients(spec, 2));
        CraftingMenu menu = openTable();
        place(menu, key(DoorCraftProduct.PAIR_KIT), true);
        for (Slot slot : inputs(menu)) {
            helper.assertTrue(slot.getItem().isEmpty() || slot.getItem().getCount() == 2, "Maximum autofill did not place two crafts per slot");
        }
        helper.assertTrue(MinecraftDoorItems.kit(take(menu)).isPresent(), "Maximum autofill did not produce a pair kit");
        helper.assertTrue(gridCount(menu, item -> !item.isEmpty()) == symbolCount(spec, null), "Maximum autofill craft consumed more than one recipe");
        clearGrid(menu);
        player.closeContainer();
    }

    private void autofillSkin(DoorForm form, RecipeBookMenu<CraftingContainer> menu) {
        clearInventory();
        DoorItemIdentity identity = DoorItemIdentity.newPersonal(form);
        ItemStack source = MinecraftDoorItems.door(identity);
        Item target = form == DoorForm.DOOR ? Items.BIRCH_DOOR : Items.BIRCH_TRAPDOOR;
        give(List.of(new ItemStack(source.getItem()), source.copy(), new ItemStack(target)));
        place(menu, skinKey(form), false);
        helper.assertTrue(gridCount(menu, item -> MinecraftDoorItems.identity(item).filter(identity::equals).isPresent()) == 1
            && gridCount(menu, item -> item.is(target)) == 1, "Skin autofill did not place the dimensional door and its new skin for " + form);
        ItemStack autofilled = take(menu);
        helper.assertTrue(autofilled.is(target) && MinecraftDoorItems.identity(autofilled).filter(identity::equals).isPresent(),
            "Skin autofill did not keep the door identity for " + form);
        helper.assertTrue(inventoryCount(item -> item.is(source.getItem()) && MinecraftDoorItems.identity(item).isEmpty()) == 1,
            "Skin autofill consumed the same-material decoy for " + form);
        inputs(menu).get(0).set(source.copy());
        inputs(menu).get(1).set(new ItemStack(target));
        ItemStack manual = result(menu).getItem().copy();
        clearGrid(menu);
        helper.assertTrue(ItemStack.isSameItemSameTags(autofilled, manual), "Skin autofill result differs from manual crafting for " + form);
        if (menu != player.inventoryMenu) {
            player.closeContainer();
        }
    }

    private void rejectMissingRune() {
        clearInventory();
        List<ItemStack> ingredients = new ArrayList<>(ingredients(DoorCraftProduct.PAIR_KIT.defaultSpec(), 1));
        ingredients.removeIf(MinecraftDoorItems::isWormholeRune);
        ingredients.add(new ItemStack(Items.DARK_PRISMARINE));
        give(ingredients);
        CraftingMenu menu = openTable();
        connection.drainPackets();
        place(menu, key(DoorCraftProduct.PAIR_KIT), false);
        helper.assertTrue(gridCount(menu, item -> !item.isEmpty()) == 0 && result(menu).getItem().isEmpty(),
            "Autofill accepted ordinary dark prismarine as a Wormhole Rune");
        boolean ghost = false;
        for (Object packet : connection.drainPackets()) {
            ghost |= packet instanceof ClientboundPlaceGhostRecipePacket placed && placed.getContainerId() == menu.containerId;
        }
        helper.assertTrue(ghost, "Missing rune autofill did not show the ghost recipe");
        player.closeContainer();
    }

    private void rejectOversizedInventoryPlacement() {
        clearInventory();
        give(ingredients(DoorCraftProduct.PUBLIC_DOOR.defaultSpec(), 1));
        place(player.inventoryMenu, key(DoorCraftProduct.PUBLIC_DOOR), false);
        helper.assertTrue(gridCount(player.inventoryMenu, item -> !item.isEmpty()) == 0,
            "A three-row door recipe was placed into the two-by-two inventory grid");
        clearInventory();
    }

    private void assertRevoked() {
        helper.assertTrue(runtime.recipeBook().doorRecipes().size() == doorKeys().size(),
            "Revoking one player's permission removed server recipes");
        List<Object> packets = connection.drainPackets();
        Set<ResourceLocation> removed = new HashSet<>();
        for (Object packet : packets) {
            if (packet instanceof ClientboundRecipePacket remove && remove.getState() == ClientboundRecipePacket.State.REMOVE) {
                removed.addAll(remove.getRecipes());
            }
        }
        for (ResourceLocation key : doorKeys()) {
            helper.assertTrue(removed.containsAll(displays(key)), "Revoked door recipe was not removed from the client book: " + key);
        }
        List<ResourceLocation> wand = displays(WAND);
        helper.assertTrue(addedDisplays(packets).containsAll(wand) && !removed.containsAll(wand),
            "Revoking door crafting removed the Portal Wand recipe from the client book");
        CraftingMenu menu = openTable();
        fill(menu, DoorCraftProduct.PERSONAL_DOOR.defaultSpec());
        helper.assertTrue(MinecraftDoorItems.identity(result(menu).getItem()).isPresent(),
            "Manual crafting no longer matched the registered personal door recipe");
        clearGrid(menu);
        player.closeContainer();
    }

    private void assertDisabled() {
        ResourceLocation pair = key(DoorCraftProduct.PAIR_KIT);
        List<ResourceLocation> remaining = new ArrayList<>(doorKeys());
        remaining.remove(pair);
        assertBook(remaining, List.of(pair));
        helper.assertTrue(runtime.recipeBook().doorRecipes().size() == remaining.size(), "Disabled pair kit recipe is still enabled");
        helper.assertTrue(registered(pair) instanceof MinecraftDoorRecipes.DoorRecipe, "Disabling the pair kit dropped its data recipe");
        List<Object> packets = connection.drainPackets();
        Set<ResourceLocation> defined = definedRecipes(packets);
        helper.assertTrue(defined.contains(WAND) && !defined.contains(pair), "Disabled pair kit recipe was still sent to the client");
        Set<ResourceLocation> added = addedDisplays(packets);
        for (ResourceLocation key : remaining) {
            helper.assertTrue(added.containsAll(displays(key)), "Restored permission did not resend the door recipe: " + key);
        }
        CraftingMenu menu = openTable();
        fill(menu, DoorCraftProduct.PAIR_KIT.defaultSpec());
        helper.assertTrue(result(menu).getItem().isEmpty(), "Disabled pair kit recipe still crafted");
        clearGrid(menu);
        player.closeContainer();
    }

    private void assertSameProduct(DoorCraftProduct product, ItemStack autofilled, ItemStack manual) {
        helper.assertTrue(autofilled.is(manual.getItem()) && autofilled.hasCustomHoverName() == manual.hasCustomHoverName()
            && Objects.equals(autofilled.getHoverName(), manual.getHoverName()),
            "Autofilled " + product + " differs from manual crafting");
        switch (product.kind()) {
            case PAIR -> {
                MinecraftDoorItems.PairKit filled = MinecraftDoorItems.kit(autofilled).orElse(null);
                MinecraftDoorItems.PairKit crafted = MinecraftDoorItems.kit(manual).orElse(null);
                helper.assertTrue(filled != null && crafted != null && filled.form() == product.form() && crafted.form() == product.form()
                    && !filled.kitId().equals(crafted.kitId()), "Autofilled " + product + " kit differs from manual crafting");
            }
            case PERSONAL, PUBLIC -> {
                DoorItemIdentity filled = MinecraftDoorItems.identity(autofilled).orElse(null);
                DoorItemIdentity crafted = MinecraftDoorItems.identity(manual).orElse(null);
                helper.assertTrue(filled != null && crafted != null && filled.kind() == product.kind() && crafted.kind() == product.kind()
                    && filled.form() == product.form() && crafted.form() == product.form() && !filled.itemId().equals(crafted.itemId()),
                    "Autofilled " + product + " identity differs from manual crafting");
            }
            case RETURN -> throw new IllegalStateException("Return doors are not crafted");
        }
    }

    private void assertBook(List<ResourceLocation> present, List<ResourceLocation> absent) {
        for (ResourceLocation key : present) {
            helper.assertTrue(player.getRecipeBook().contains(key), "Recipe book is missing " + key);
        }
        for (ResourceLocation key : absent) {
            helper.assertTrue(!player.getRecipeBook().contains(key), "Recipe book still contains " + key);
        }
    }

    private Recipe<?> registered(ResourceLocation key) {
        Optional<? extends Recipe<?>> holder = server.getRecipeManager().byKey(key);
        helper.assertTrue(holder.isPresent(), "Door recipe is missing from the server recipe manager: " + key);
        return holder.orElseThrow();
    }

    private List<ResourceLocation> displays(ResourceLocation key) {
        List<ResourceLocation> ids = new ArrayList<>(1);
        server.getRecipeManager().byKey(key).filter(recipe -> !recipe.isSpecial() && !recipe.isIncomplete())
            .ifPresent(recipe -> ids.add(recipe.getId()));
        return ids;
    }

    private static Set<ResourceLocation> definedRecipes(List<Object> packets) {
        Set<ResourceLocation> defined = new HashSet<>();
        for (Object packet : packets) {
            if (packet instanceof ClientboundUpdateRecipesPacket update) {
                for (Recipe<?> recipe : update.getRecipes()) {
                    defined.add(recipe.getId());
                }
            }
        }
        return defined;
    }

    private static ResourceLocation serializer(Recipe<?> recipe) {
        return BuiltInRegistries.RECIPE_SERIALIZER.getKey(recipe.getSerializer());
    }

    private static ResourceLocation key(DoorCraftProduct product) {
        return new ResourceLocation("wormholes", product.recipeName());
    }

    private static ResourceLocation skinKey(DoorForm form) {
        return new ResourceLocation("wormholes", form == DoorForm.DOOR ? "dimensional_door_skin" : "dimensional_trapdoor_skin");
    }

    private static List<ResourceLocation> doorKeys() {
        List<ResourceLocation> keys = new ArrayList<>(DoorCraftProduct.values().length + DoorForm.values().length);
        for (DoorCraftProduct product : DoorCraftProduct.values()) {
            keys.add(key(product));
        }
        for (DoorForm form : DoorForm.values()) {
            keys.add(skinKey(form));
        }
        return List.copyOf(keys);
    }

    private static List<ResourceLocation> allKeys() {
        List<ResourceLocation> keys = new ArrayList<>(doorKeys());
        keys.addFirst(WAND);
        return List.copyOf(keys);
    }

    private static Set<ResourceLocation> addedDisplays(List<Object> packets) {
        // 1.20.1 sends the recipe definition and the recipe-book unlock as separate packets; count a recipe only when both arrived.
        Set<ResourceLocation> defined = new HashSet<>();
        Set<ResourceLocation> ids = new HashSet<>();
        for (Object packet : packets) {
            if (packet instanceof ClientboundUpdateRecipesPacket update) {
                for (Recipe<?> recipe : update.getRecipes()) {
                    defined.add(recipe.getId());
                }
            } else if (packet instanceof ClientboundRecipePacket add && add.getState() != ClientboundRecipePacket.State.REMOVE) {
                ids.addAll(add.getRecipes());
            }
        }
        ids.retainAll(defined);
        return ids;
    }

    private void place(RecipeBookMenu<CraftingContainer> menu, ResourceLocation key, boolean maximum) {
        List<ResourceLocation> ids = displays(key);
        helper.assertTrue(ids.size() == 1, "Door recipe has no display to place: " + key);
        player.connection.handlePlaceRecipe(new ServerboundPlaceRecipePacket(menu.containerId, registered(ids.getFirst()), maximum));
    }

    private CraftingMenu openTable() {
        player.openMenu(new SimpleMenuProvider((id, inventory, owner) -> new CraftingMenu(id, inventory, ContainerLevelAccess.create(level, table)),
            Component.literal("Crafting")));
        helper.assertTrue(player.containerMenu instanceof CraftingMenu, "Crafting table menu did not open");
        return (CraftingMenu) player.containerMenu;
    }

    private ItemStack take(RecipeBookMenu<CraftingContainer> menu) {
        menu.clicked(0, 0, ClickType.PICKUP, player);
        ItemStack carried = menu.getCarried().copy();
        menu.setCarried(ItemStack.EMPTY);
        helper.assertTrue(!carried.isEmpty(), "Autofilled recipe produced no result");
        return carried;
    }

    private void fill(CraftingMenu menu, DoorRecipeSpec spec) {
        List<String> rows = spec.shape().rows();
        for (int y = 0; y < rows.size(); y++) {
            for (int x = 0; x < rows.get(y).length(); x++) {
                char symbol = rows.get(y).charAt(x);
                if (symbol != ' ') {
                    inputs(menu).get(x + y * 3).set(sample(spec.ingredients().get(symbol)));
                }
            }
        }
    }

    private void clearGrid(RecipeBookMenu<CraftingContainer> menu) {
        for (Slot slot : inputs(menu)) {
            slot.set(ItemStack.EMPTY);
        }
        result(menu).set(ItemStack.EMPTY);
    }

    private static Slot result(RecipeBookMenu<CraftingContainer> menu) {
        return menu.getSlot(menu.getResultSlotIndex());
    }

    private static List<Slot> inputs(RecipeBookMenu<CraftingContainer> menu) {
        int size = menu.getGridWidth() * menu.getGridHeight();
        List<Slot> slots = new ArrayList<>(size);
        for (int index = 1; index <= size; index++) {
            slots.add(menu.getSlot(index));
        }
        return List.copyOf(slots);
    }

    private List<ItemStack> ingredients(DoorRecipeSpec spec, int sets) {
        Map<Character, Integer> counts = new LinkedHashMap<>();
        for (String row : spec.shape().rows()) {
            for (int x = 0; x < row.length(); x++) {
                if (row.charAt(x) != ' ') {
                    counts.merge(row.charAt(x), 1, Integer::sum);
                }
            }
        }
        List<ItemStack> stacks = new ArrayList<>(counts.size());
        for (Map.Entry<Character, Integer> count : counts.entrySet()) {
            stacks.add(sample(spec.ingredients().get(count.getKey())).copyWithCount(count.getValue() * sets));
        }
        return stacks;
    }

    private static int symbolCount(DoorRecipeSpec spec, String token) {
        int count = 0;
        for (String row : spec.shape().rows()) {
            for (int x = 0; x < row.length(); x++) {
                char symbol = row.charAt(x);
                if (symbol != ' ' && (token == null || spec.ingredients().get(symbol).equals(token))) {
                    count++;
                }
            }
        }
        return count;
    }

    private ItemStack sample(String token) {
        return switch (token) {
            case "#wormhole-rune" -> MinecraftPortalItems.of(runtime).wormholeRune();
            case "#doors" -> new ItemStack(Items.OAK_DOOR);
            case "#trapdoors" -> new ItemStack(Items.OAK_TRAPDOOR);
            default -> new ItemStack(BuiltInRegistries.ITEM.getOptional(new ResourceLocation("minecraft", token.toLowerCase(Locale.ROOT)))
                .orElseThrow(() -> new IllegalStateException("Unknown recipe sample " + token)));
        };
    }

    private int gridCount(RecipeBookMenu<CraftingContainer> menu, Predicate<ItemStack> filter) {
        int count = 0;
        for (Slot slot : inputs(menu)) {
            if (!slot.getItem().isEmpty() && filter.test(slot.getItem())) {
                count += slot.getItem().getCount();
            }
        }
        return count;
    }

    private int inventoryCount(Predicate<ItemStack> filter) {
        int count = 0;
        for (ItemStack item : player.getInventory().items) {
            if (!item.isEmpty() && filter.test(item)) {
                count += item.getCount();
            }
        }
        return count;
    }

    private void give(List<ItemStack> items) {
        for (ItemStack item : items) {
            helper.assertTrue(player.getInventory().add(item.copy()), "Test player inventory is full");
        }
    }

    private void clearInventory() {
        player.getInventory().clearContent();
    }

    private void command(String input) {
        try {
            server.getCommands().getDispatcher().execute(input, server.createCommandSourceStack());
        } catch (CommandSyntaxException failure) {
            throw new IllegalStateException("Could not run recipe book command: " + input, failure);
        }
    }

    private void playerCommand(String input) {
        try {
            helper.assertTrue(server.getCommands().getDispatcher().execute(input, player.createCommandSourceStack()) == 1,
                "Player command failed: " + input);
        } catch (CommandSyntaxException failure) {
            throw new IllegalStateException("Could not run player command: " + input, failure);
        }
    }

    private void cleanup() {
        if (cleaned) {
            return;
        }
        cleaned = true;
        runtime.configuration().settings().getRecipes().pairKit.enabled = true;
        if (overridePack != null) {
            deleteOverridePack();
            server.getPackRepository().reload();
            server.reloadResources(originalPacks);
        }
        if (languageFile != null) {
            restoreTestLanguage();
            runtime.configuration().setLanguage(originalLanguage);
            command("wormholes reload");
        }
        if (player != null) {
            player.closeContainer();
            player.getInventory().clearContent();
        }
        if (connection != null) {
            connection.close();
        }
        if (permissions != null) {
            try {
                permissions.close();
            } catch (Exception failure) {
                LoggerFactory.getLogger("WormholesGameTest").error("Could not remove recipe book permissions", failure);
            }
        }
        level.setBlockAndUpdate(table, Blocks.AIR.defaultBlockState());
    }
}
