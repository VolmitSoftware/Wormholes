package art.arcane.wormholes.modded;

import art.arcane.volmlib.util.localization.LinesKey;
import art.arcane.volmlib.util.localization.MessageArgs;
import art.arcane.wormholes.door.DoorAccessPolicy;
import art.arcane.wormholes.door.DoorCraftProduct;
import art.arcane.wormholes.door.DoorForm;
import art.arcane.wormholes.door.DoorItemIdentity;
import art.arcane.wormholes.door.DoorRecipeSpec;
import art.arcane.wormholes.localization.WormholesMessageRenderer;
import art.arcane.wormholes.localization.WormholesMessages;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.netty.buffer.Unpooled;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.ExecutionCommandSource;
import net.minecraft.commands.ParseContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundPlaceGhostRecipePacket;
import net.minecraft.network.protocol.game.ClientboundRecipeBookAddPacket;
import net.minecraft.network.protocol.game.ClientboundRecipeBookRemovePacket;
import net.minecraft.network.protocol.game.ServerboundPlaceRecipePacket;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.inventory.AbstractCraftingMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import net.minecraft.world.item.crafting.display.RecipeDisplayId;
import net.minecraft.world.item.crafting.display.SlotDisplay;
import net.minecraft.world.level.block.Blocks;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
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
import java.util.Comparator;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.server.packs.repository.PackRepository;

public final class MinecraftRecipeBookGameTest {
    private static final String NAME = "recipe-book";
    private static final String ITEMS_NODE = "wormholes.admin.items";
    private static final String TEST_LOCALE = "de_DE";
    private static final String TEST_WAND_NAME = "Testwand";
    private static final String PACK_NAME = "wormholes_recipe_override";
    private static final String PACK_ID = "file/" + PACK_NAME;
    private static final ResourceKey<Recipe<?>> WAND_RECIPE = recipeKey("portal_wand");
    private static final List<ResourceKey<Recipe<?>>> DOOR_KEYS = doorKeys();
    private static final List<ResourceKey<Recipe<?>>> ALL_KEYS = allKeys();

    private final GameTestHelper helper;
    private final WormholesModRuntime runtime;
    private final MinecraftServer server;
    private final ServerLevel level;
    private final UUID playerId = NameAndId.createOffline(NAME).id();
    private final BlockPos table;
    private boolean permitted = true;
    private AutoCloseable permissions;
    private MinecraftGameTestPlayer connection;
    private ServerPlayer player;
    private CompletableFuture<Void> persisted;
    private CompletableFuture<Void> reloading;
    private Path overridePack;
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
            RecipeHolder<?> holder = registered(key(product));
            helper.assertTrue(holder.value() instanceof MinecraftDoorRecipes.ProductRecipe recipe && recipe.product() == product,
                "Door recipe has the wrong type: " + holder.id());
        }
        for (DoorForm form : DoorForm.values()) {
            RecipeHolder<?> holder = registered(skinKey(form));
            helper.assertTrue(holder.value() instanceof MinecraftDoorRecipes.SkinRecipe skin && skin.form() == form,
                "Door skin recipe has the wrong type: " + holder.id());
        }
        for (ResourceKey<Recipe<?>> key : DOOR_KEYS) {
            RecipeHolder<?> holder = registered(key);
            helper.assertTrue(!holder.value().isSpecial() && !holder.value().placementInfo().isImpossibleToPlace(),
                "Door recipe is hidden from the recipe book: " + key);
            helper.assertTrue(displays(key).size() == 1, "Door recipe has no recipe-book display: " + key);
        }
        helper.assertTrue(runtime.recipeBook().doorRecipes().size() == DOOR_KEYS.size(),
            "Enabled door recipes were not all registered");
        RecipeHolder<?> wand = registered(WAND_RECIPE);
        helper.assertTrue(wand.value() instanceof MinecraftWandRecipe
            && !wand.value().isSpecial() && displays(WAND_RECIPE).size() == 1, "Portal Wand recipe is not a recipe-book recipe");
        helper.assertTrue(runtime.recipeBook().sharedRecipes().contains(wand), "Portal Wand recipe is not shared with every player");
        assertClientRecipes(ALL_KEYS, List.of());
        level.setBlockAndUpdate(table, Blocks.CRAFTING_TABLE.defaultBlockState());
        connection = MinecraftGameTestPlayer.connect(runtime, level, NAME);
        player = connection.player();
        player.setPos(table.getX() + 0.5, table.getY(), table.getZ() + 1.5);
        assertBook(ALL_KEYS, List.of());
        Set<RecipeDisplayId> added = addedDisplays(connection.drainPackets());
        for (ResourceKey<Recipe<?>> key : ALL_KEYS) {
            helper.assertTrue(added.containsAll(displays(key)), "Join did not send the recipe to the client book: " + key);
        }
        autofillWand(openTable());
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
        wandIsNotABlazeRod();
        disableDoorsKeepsWand();
        LoggerFactory.getLogger("WormholesGameTest").info("WORMHOLES_GAME_TEST_PASS recipe_book_runtime data_registered unlocked autofill_wand autofill_products autofill_maximum autofill_skins ghost_missing_rune wand_not_blaze_rod doors_disabled_wand_kept");
        permitted = false;
        command("wormholes reload");
        helper.startSequence()
            .thenWaitUntil(() -> assertBook(List.of(WAND_RECIPE), DOOR_KEYS))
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
                "Re-enabled pair kit recipe was not granted"))
            .thenIdle(20)
            .thenExecute(() -> {
                assertBook(ALL_KEYS, List.of());
                helper.assertTrue(addedDisplays(connection.drainPackets()).containsAll(displays(key(DoorCraftProduct.PAIR_KIT))),
                    "Re-enabled pair kit recipe was not sent to the client book");
                loadedRecipes = server.getRecipeManager();
                command("reload");
            })
            .thenWaitUntil(() -> helper.assertTrue(server.getRecipeManager() != loadedRecipes, "Datapack reload did not finish"))
            .thenExecute(() -> {
                for (ResourceKey<Recipe<?>> key : DOOR_KEYS) {
                    helper.assertTrue(registered(key).value() instanceof MinecraftDoorRecipes.DoorRecipe && displays(key).size() == 1,
                        "Datapack reload dropped the door recipe: " + key);
                }
                helper.assertTrue(displays(WAND_RECIPE).size() == 1, "Datapack reload dropped the Portal Wand recipe");
                assertBook(ALL_KEYS, List.of());
                Set<RecipeDisplayId> resent = addedDisplays(connection.drainPackets());
                for (ResourceKey<Recipe<?>> key : ALL_KEYS) {
                    helper.assertTrue(resent.containsAll(displays(key)), "Datapack reload did not resend the recipe: " + key);
                }
                assertClientRecipes(ALL_KEYS, List.of());
                autofillProduct(DoorCraftProduct.PERSONAL_TRAPDOOR);
                autofillWand(openTable());
                LoggerFactory.getLogger("WormholesGameTest").info("WORMHOLES_GAME_TEST_PASS recipe_book_runtime permission_resync disabled_unmatched reenabled_unlocked datapack_reload");
                loadedRecipes = server.getRecipeManager();
                reloading = enableOverridePack();
            })
            .thenWaitUntil(() -> helper.assertTrue(reloading.isDone() && server.getRecipeManager() != loadedRecipes, "Override datapack did not load"))
            .thenIdle(5)
            .thenExecute(() -> {
                reloading.join();
                assertOverridden();
                loadedRecipes = server.getRecipeManager();
                reloading = disableOverridePack();
            })
            .thenWaitUntil(() -> helper.assertTrue(reloading.isDone() && server.getRecipeManager() != loadedRecipes, "Override datapack did not unload"))
            .thenIdle(5)
            .thenExecute(() -> {
                reloading.join();
                removeOverridePack();
                for (ResourceKey<Recipe<?>> key : ALL_KEYS) {
                    registered(key);
                }
                assertBook(ALL_KEYS, List.of());
                assertClientRecipes(ALL_KEYS, List.of());
                helper.assertTrue(((ShapedRecipe) clientRecipes().get(key(DoorCraftProduct.PERSONAL_DOOR))).getWidth() == 3,
                    "Recipe sync kept the override personal door grid after the datapack was removed");
                autofillProduct(DoorCraftProduct.PERSONAL_DOOR);
                LoggerFactory.getLogger("WormholesGameTest").info("WORMHOLES_GAME_TEST_PASS recipe_book_runtime datapack_override_replace datapack_override_remove datapack_override_restored client_recipes_follow_data");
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
            .thenExecute(() -> {
                ItemStack resent = ItemStack.EMPTY;
                for (Object packet : connection.drainPackets()) {
                    if (packet instanceof ClientboundRecipeBookAddPacket add) {
                        for (ClientboundRecipeBookAddPacket.Entry entry : add.entries()) {
                            if (entry.contents().display().result() instanceof SlotDisplay.ItemStackSlotDisplay result
                                && MinecraftPortalTools.isWand(result.stack().create())) {
                                resent = result.stack().create();
                            }
                        }
                    }
                }
                helper.assertTrue(TEST_WAND_NAME.equals(resent.getHoverName().getString()),
                    "Language reload did not resend the localized Portal Wand to the client recipe book");
                helper.assertTrue(TEST_WAND_NAME.equals(((ShapedRecipe) clientRecipes().get(WAND_RECIPE)).assemble(CraftingInput.EMPTY).getHoverName().getString()),
                    "Language reload did not localize the Portal Wand in the recipe sync");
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
        ItemStack manual = menu.getResultSlot().getItem().copy();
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
        place(menu, WAND_RECIPE, false);
        helper.assertTrue(gridCount(menu, item -> item.is(Items.GLOWSTONE_DUST)) == 3
            && gridCount(menu, item -> item.is(Items.BLAZE_ROD) && !MinecraftPortalTools.isWand(item)) == 1
            && gridCount(menu, MinecraftPortalTools::isWand) == 0, "Autofill did not place the Portal Wand ingredients");
        ItemStack autofilled = take(menu);
        helper.assertTrue(MinecraftPortalTools.isWand(autofilled) && ItemStack.isSameItemSameComponents(autofilled, commanded),
            "Autofilled Portal Wand differs from the /wormholes wand item");
        helper.assertTrue(ItemStack.isSameItemSameComponents(autofilled, wandResult()), "Autofilled Portal Wand differs from the recipe-book result");
        helper.assertTrue(gridCount(menu, item -> !item.isEmpty()) == 0 && inventoryCount(MinecraftPortalTools::isWand) == 1,
            "Portal Wand autofill consumed the wrong items");
        menu.getInputGridSlots().get(0).set(new ItemStack(Items.GLOWSTONE_DUST));
        menu.getInputGridSlots().get(2).set(new ItemStack(Items.GLOWSTONE_DUST));
        menu.getInputGridSlots().get(4).set(new ItemStack(Items.BLAZE_ROD));
        menu.getInputGridSlots().get(7).set(new ItemStack(Items.GLOWSTONE_DUST));
        ItemStack manual = menu.getResultSlot().getItem().copy();
        clearGrid(menu);
        helper.assertTrue(ItemStack.isSameItemSameComponents(autofilled, manual), "Autofilled Portal Wand differs from manual crafting");
        player.closeContainer();
        return autofilled;
    }

    private void assertBukkitTool(ItemStack item, Item material, LinesKey name) {
        String legacy = WormholesMessageRenderer.legacyLines(runtime.localization().snapshot(null).resolve(name, MessageArgs.empty())).getFirst();
        Holder<Enchantment> infinity = server.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.INFINITY);
        helper.assertTrue(item.is(material) && item.getCount() == 1, "Wormholes tool has the wrong item: " + item);
        helper.assertTrue(MinecraftLegacyText.component(legacy).equals(item.get(DataComponents.CUSTOM_NAME)),
            "Wormholes tool name differs from the server language: " + item.get(DataComponents.CUSTOM_NAME));
        helper.assertTrue(item.getEnchantments().size() == 1 && item.getEnchantments().getLevel(infinity) == 1
            && item.getOrDefault(DataComponents.TOOLTIP_DISPLAY, TooltipDisplay.DEFAULT).shows(DataComponents.ENCHANTMENTS)
            && !item.has(DataComponents.ENCHANTMENT_GLINT_OVERRIDE), "Wormholes tool does not carry a visible Infinity enchantment: " + item);
        helper.assertTrue(item.getOrDefault(DataComponents.LORE, ItemLore.EMPTY).lines().isEmpty(), "Wormholes tool has lore: " + item);
        List<String> tooltip = new ArrayList<>(2);
        for (Component line : item.getTooltipLines(Item.TooltipContext.of(server.registryAccess()), player, TooltipFlag.NORMAL)) {
            tooltip.add(line.getString());
        }
        helper.assertTrue(tooltip.equals(List.of(item.getHoverName().getString(), Enchantment.getFullname(infinity, 1).getString())),
            "Wormholes tool tooltip differs from the Bukkit item: " + tooltip);
    }

    private ItemStack wandResult() {
        List<ItemStack> results = new ArrayList<>(1);
        server.getRecipeManager().listDisplaysForRecipe(WAND_RECIPE, entry -> {
            if (entry.display().result() instanceof SlotDisplay.ItemStackSlotDisplay result) {
                results.add(result.stack().create());
            }
        });
        helper.assertTrue(results.size() == 1, "Portal Wand recipe has no item result");
        return results.getFirst();
    }

    private ItemStack only(Predicate<ItemStack> filter) {
        ItemStack found = ItemStack.EMPTY;
        for (ItemStack item : player.getInventory().getNonEquipmentItems()) {
            if (!item.isEmpty() && filter.test(item)) {
                helper.assertTrue(found.isEmpty(), "The /wormholes wand command gave duplicate items");
                found = item.copy();
            }
        }
        helper.assertTrue(!found.isEmpty(), "The /wormholes wand command did not give the expected item");
        return found;
    }

    private void installTestLanguage() {
        languageFile = server.getServerDirectory().resolve("config/wormholes/languages/" + TEST_LOCALE + ".toml");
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

    private void disableDoorsKeepsWand() {
        runtime.configuration().settings().getMain().dimensionalDoorsEnabled = false;
        try {
            runtime.recipeBook().refresh();
            helper.assertTrue(runtime.recipeBook().doorRecipes().isEmpty() && displays(WAND_RECIPE).size() == 1,
                "Disabling Dimensional Doors did not leave only the Portal Wand recipe");
            for (ResourceKey<Recipe<?>> key : DOOR_KEYS) {
                registered(key);
            }
            assertBook(List.of(WAND_RECIPE), DOOR_KEYS);
            CraftingMenu menu = openTable();
            fill(menu, DoorCraftProduct.PERSONAL_DOOR.defaultSpec());
            helper.assertTrue(menu.getResultSlot().getItem().isEmpty(), "Disabled Dimensional Doors still crafted a door");
            clearGrid(menu);
            player.closeContainer();
        } finally {
            runtime.configuration().settings().getMain().dimensionalDoorsEnabled = true;
            runtime.recipeBook().refresh();
        }
        assertBook(ALL_KEYS, List.of());
        connection.drainPackets();
    }

    private void autofillMaximum() {
        clearInventory();
        DoorRecipeSpec spec = DoorCraftProduct.PAIR_KIT.defaultSpec();
        give(ingredients(spec, 2));
        CraftingMenu menu = openTable();
        place(menu, key(DoorCraftProduct.PAIR_KIT), true);
        for (Slot slot : menu.getInputGridSlots()) {
            helper.assertTrue(slot.getItem().isEmpty() || slot.getItem().getCount() == 2, "Maximum autofill did not place two crafts per slot");
        }
        helper.assertTrue(MinecraftDoorItems.kit(take(menu)).isPresent(), "Maximum autofill did not produce a pair kit");
        helper.assertTrue(gridCount(menu, item -> !item.isEmpty()) == symbolCount(spec, null), "Maximum autofill craft consumed more than one recipe");
        clearGrid(menu);
        player.closeContainer();
    }

    private void autofillSkin(DoorForm form, AbstractCraftingMenu menu) {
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
        menu.getInputGridSlots().get(0).set(source.copy());
        menu.getInputGridSlots().get(1).set(new ItemStack(target));
        ItemStack manual = menu.getResultSlot().getItem().copy();
        clearGrid(menu);
        helper.assertTrue(ItemStack.isSameItemSameComponents(autofilled, manual), "Skin autofill result differs from manual crafting for " + form);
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
        helper.assertTrue(gridCount(menu, item -> !item.isEmpty()) == 0 && menu.getResultSlot().getItem().isEmpty(),
            "Autofill accepted ordinary dark prismarine as a Wormhole Rune");
        boolean ghost = false;
        for (Object packet : connection.drainPackets()) {
            ghost |= packet instanceof ClientboundPlaceGhostRecipePacket placed && placed.containerId() == menu.containerId;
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
        helper.assertTrue(runtime.recipeBook().doorRecipes().size() == DOOR_KEYS.size(),
            "Revoking one player's permission removed server recipes");
        List<Object> packets = connection.drainPackets();
        Set<RecipeDisplayId> removed = new HashSet<>();
        for (Object packet : packets) {
            if (packet instanceof ClientboundRecipeBookRemovePacket remove) {
                removed.addAll(remove.recipes());
            }
        }
        for (ResourceKey<Recipe<?>> key : DOOR_KEYS) {
            helper.assertTrue(removed.containsAll(displays(key)), "Revoked door recipe was not removed from the client book: " + key);
        }
        List<RecipeDisplayId> wand = displays(WAND_RECIPE);
        helper.assertTrue(addedDisplays(packets).containsAll(wand) && !removed.containsAll(wand),
            "Revoking door crafting removed the Portal Wand recipe from the client book");
        CraftingMenu menu = openTable();
        fill(menu, DoorCraftProduct.PERSONAL_DOOR.defaultSpec());
        helper.assertTrue(MinecraftDoorItems.identity(menu.getResultSlot().getItem()).isPresent(),
            "Manual crafting no longer matched the registered personal door recipe");
        clearGrid(menu);
        player.closeContainer();
    }

    private void assertDisabled() {
        ResourceKey<Recipe<?>> pair = key(DoorCraftProduct.PAIR_KIT);
        List<ResourceKey<Recipe<?>>> remaining = new ArrayList<>(DOOR_KEYS);
        remaining.remove(pair);
        assertBook(remaining, List.of(pair));
        helper.assertTrue(runtime.recipeBook().doorRecipes().size() == remaining.size(), "Disabled pair kit recipe is still enabled");
        registered(pair);
        Set<RecipeDisplayId> added = addedDisplays(connection.drainPackets());
        for (ResourceKey<Recipe<?>> key : remaining) {
            helper.assertTrue(added.containsAll(displays(key)), "Restored permission did not resend the door recipe: " + key);
        }
        CraftingMenu menu = openTable();
        fill(menu, DoorCraftProduct.PAIR_KIT.defaultSpec());
        helper.assertTrue(menu.getResultSlot().getItem().isEmpty(), "Disabled pair kit recipe still crafted");
        clearGrid(menu);
        player.closeContainer();
    }

    private void assertSameProduct(DoorCraftProduct product, ItemStack autofilled, ItemStack manual) {
        helper.assertTrue(autofilled.is(manual.getItem()) && Objects.equals(autofilled.get(DataComponents.CUSTOM_NAME), manual.get(DataComponents.CUSTOM_NAME)),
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

    private void assertBook(List<ResourceKey<Recipe<?>>> present, List<ResourceKey<Recipe<?>>> absent) {
        for (ResourceKey<Recipe<?>> key : present) {
            helper.assertTrue(player.getRecipeBook().contains(key), "Recipe book is missing " + key);
        }
        for (ResourceKey<Recipe<?>> key : absent) {
            helper.assertTrue(!player.getRecipeBook().contains(key), "Recipe book still contains " + key);
        }
    }

    private RecipeHolder<?> registered(ResourceKey<Recipe<?>> key) {
        Optional<RecipeHolder<?>> holder = server.getRecipeManager().byKey(key);
        helper.assertTrue(holder.isPresent(), "Door recipe is missing from the server recipe manager: " + key);
        return holder.orElseThrow();
    }

    private List<RecipeDisplayId> displays(ResourceKey<Recipe<?>> key) {
        List<RecipeDisplayId> ids = new ArrayList<>(1);
        server.getRecipeManager().listDisplaysForRecipe(key, entry -> ids.add(entry.id()));
        return ids;
    }

    private static Set<RecipeDisplayId> addedDisplays(List<Object> packets) {
        Set<RecipeDisplayId> ids = new HashSet<>();
        for (Object packet : packets) {
            if (packet instanceof ClientboundRecipeBookAddPacket add) {
                for (ClientboundRecipeBookAddPacket.Entry entry : add.entries()) {
                    ids.add(entry.contents().id());
                }
            }
        }
        return ids;
    }

    private void place(AbstractCraftingMenu menu, ResourceKey<Recipe<?>> key, boolean maximum) {
        List<RecipeDisplayId> ids = displays(key);
        helper.assertTrue(ids.size() == 1, "Door recipe has no display to place: " + key);
        player.connection.handlePlaceRecipe(new ServerboundPlaceRecipePacket(menu.containerId, ids.getFirst(), maximum));
    }

    private CraftingMenu openTable() {
        player.openMenu(new SimpleMenuProvider((id, inventory, owner) -> new CraftingMenu(id, inventory, ContainerLevelAccess.create(level, table)),
            Component.literal("Crafting")));
        helper.assertTrue(player.containerMenu instanceof CraftingMenu, "Crafting table menu did not open");
        return (CraftingMenu) player.containerMenu;
    }

    private ItemStack take(AbstractCraftingMenu menu) {
        menu.clicked(0, 0, ContainerInput.PICKUP, player);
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
                    menu.getInputGridSlots().get(x + y * 3).set(sample(spec.ingredients().get(symbol)));
                }
            }
        }
    }

    private void clearGrid(AbstractCraftingMenu menu) {
        for (Slot slot : menu.getInputGridSlots()) {
            slot.set(ItemStack.EMPTY);
        }
        menu.getResultSlot().set(ItemStack.EMPTY);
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
            default -> new ItemStack(BuiltInRegistries.ITEM.getOptional(Identifier.fromNamespaceAndPath("minecraft", token.toLowerCase(Locale.ROOT)))
                .orElseThrow(() -> new IllegalStateException("Unknown recipe sample " + token)));
        };
    }

    private int gridCount(AbstractCraftingMenu menu, Predicate<ItemStack> filter) {
        int count = 0;
        for (Slot slot : menu.getInputGridSlots()) {
            if (!slot.getItem().isEmpty() && filter.test(slot.getItem())) {
                count += slot.getItem().getCount();
            }
        }
        return count;
    }

    private int inventoryCount(Predicate<ItemStack> filter) {
        int count = 0;
        for (ItemStack item : player.getInventory().getNonEquipmentItems()) {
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
            CommandSourceStack source = server.createCommandSourceStack();
            server.getCommands().parseBox().parse(input, ParseContext.of(source)).unpack()
                .executeAll(source, ExecutionCommandSource.resultConsumer());
        } catch (CommandSyntaxException failure) {
            throw new IllegalStateException("Could not run recipe book command: " + input, failure);
        }
    }

    private void playerCommand(String input) {
        try {
            CommandSourceStack source = player.createCommandSourceStack();
            helper.assertTrue(server.getCommands().parseBox().parse(input, ParseContext.of(source)).unpack()
                .executeAll(source, ExecutionCommandSource.resultConsumer()) == 1,
                "Player command failed: " + input);
        } catch (CommandSyntaxException failure) {
            throw new IllegalStateException("Could not run player command: " + input, failure);
        }
    }

    private static ResourceKey<Recipe<?>> recipeKey(String name) {
        return ResourceKey.create(Registries.RECIPE, Identifier.fromNamespaceAndPath("wormholes", name));
    }

    private static ResourceKey<Recipe<?>> key(DoorCraftProduct product) {
        return recipeKey(product.recipeName());
    }

    private static ResourceKey<Recipe<?>> skinKey(DoorForm form) {
        return recipeKey(form == DoorForm.DOOR ? "dimensional_door_skin" : "dimensional_trapdoor_skin");
    }

    private static List<ResourceKey<Recipe<?>>> doorKeys() {
        List<ResourceKey<Recipe<?>>> keys = new ArrayList<>();
        for (DoorCraftProduct product : DoorCraftProduct.values()) {
            keys.add(key(product));
        }
        for (DoorForm form : DoorForm.values()) {
            keys.add(skinKey(form));
        }
        return List.copyOf(keys);
    }

    private static List<ResourceKey<Recipe<?>>> allKeys() {
        List<ResourceKey<Recipe<?>>> keys = new ArrayList<>(doorKeys());
        keys.addFirst(WAND_RECIPE);
        return List.copyOf(keys);
    }

    /**
     * The Wormholes recipes the loader's recipe sync sends, through the network codec a client without Wormholes uses.
     * Without a loader sync (Forge) these are the server's own recipes, which a singleplayer recipe viewer reads.
     */
    private Map<ResourceKey<Recipe<?>>, Recipe<?>> clientRecipes() {
        Collection<RecipeHolder<?>> sent = WormholesGameTests.loaderRecipes == null ? server.getRecipeManager().getRecipes()
            : WormholesGameTests.loaderRecipes.apply(server);
        Set<ResourceKey<Recipe<?>>> wormholes = new HashSet<>(ALL_KEYS);
        Map<ResourceKey<Recipe<?>>, Recipe<?>> received = new HashMap<>();
        RegistryFriendlyByteBuf buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), server.registryAccess());
        try {
            for (RecipeHolder<?> holder : sent) {
                if (wormholes.contains(holder.id())) {
                    RecipeHolder.STREAM_CODEC.encode(buffer, holder);
                    RecipeHolder<?> decoded = RecipeHolder.STREAM_CODEC.decode(buffer);
                    received.put(decoded.id(), decoded.value());
                }
            }
        } finally {
            buffer.release();
        }
        return received;
    }

    private void assertClientRecipes(List<ResourceKey<Recipe<?>>> present, List<ResourceKey<Recipe<?>>> absent) {
        Map<ResourceKey<Recipe<?>>, Recipe<?>> received = clientRecipes();
        for (ResourceKey<Recipe<?>> key : present) {
            Recipe<?> recipe = received.get(key);
            helper.assertTrue(recipe != null && (recipe.getClass() == ShapedRecipe.class || recipe.getClass() == ShapelessRecipe.class)
                    && Identifier.DEFAULT_NAMESPACE.equals(BuiltInRegistries.RECIPE_SERIALIZER.getKey(recipe.getSerializer()).getNamespace()),
                "Recipe sync does not send a vanilla crafting recipe for " + key + ": " + recipe);
        }
        for (ResourceKey<Recipe<?>> key : absent) {
            helper.assertTrue(!received.containsKey(key), "Recipe sync still sends the removed recipe " + key);
        }
        if (present.contains(WAND_RECIPE)) {
            ItemStack wand = ((ShapedRecipe) received.get(WAND_RECIPE)).assemble(CraftingInput.EMPTY);
            helper.assertTrue(MinecraftPortalTools.isWand(wand) && ItemStack.isSameItemSameComponents(wand, wandResult()),
                "Recipe sync does not show the Portal Wand as its result: " + wand);
            assertItemKey(wand, "portal_wand");
        }
        for (DoorCraftProduct product : DoorCraftProduct.values()) {
            if (present.contains(key(product))) {
                ItemStack result = ((ShapedRecipe) received.get(key(product))).assemble(CraftingInput.EMPTY);
                ItemStack expected = MinecraftDoorRecipes.mint(product);
                helper.assertTrue(result.is(expected.getItem()) && result.getHoverName().getString().equals(expected.getHoverName().getString()),
                    "Recipe sync does not show the " + product + " as its result: " + result);
                assertItemKey(result, itemKey(product));
                assertItemKey(expected, itemKey(product));
            }
        }
        for (DoorForm form : DoorForm.values()) {
            if (present.contains(skinKey(form))) {
                ItemStack result = ((ShapelessRecipe) received.get(skinKey(form))).assemble(CraftingInput.EMPTY);
                assertItemKey(result, form == DoorForm.DOOR ? "door_skin" : "trapdoor_skin");
            }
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

    private void wandIsNotABlazeRod() {
        ItemStack wand = MinecraftPortalItems.of(runtime).wand();
        helper.assertTrue(Ingredient.of(Items.BLAZE_ROD).test(new ItemStack(Items.BLAZE_ROD)) && !Ingredient.of(Items.BLAZE_ROD).test(wand),
            "A blaze rod ingredient accepted the Portal Wand");
        ResourceKey<Recipe<?>> powder = ResourceKey.create(Registries.RECIPE, Identifier.withDefaultNamespace("blaze_powder"));
        helper.assertTrue(server.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, CraftingInput.of(1, 1, List.of(new ItemStack(Items.BLAZE_ROD))), level)
            .filter(holder -> holder.id().equals(powder)).isPresent(), "A plain blaze rod no longer crafts blaze powder");
        helper.assertTrue(server.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, CraftingInput.of(1, 1, List.of(wand)), level).isEmpty(),
            "The Portal Wand was accepted as a blaze rod by another recipe");
        List<Ingredient> pair = List.of(Ingredient.of(Items.BLAZE_ROD), Ingredient.of(Items.GLOWSTONE_DUST));
        helper.assertTrue(CraftingInput.of(2, 1, List.of(new ItemStack(Items.BLAZE_ROD), new ItemStack(Items.GLOWSTONE_DUST)))
                .stackedContents().canCraft(pair, null)
                && !CraftingInput.of(2, 1, List.of(wand, new ItemStack(Items.GLOWSTONE_DUST))).stackedContents().canCraft(pair, null),
            "Shapeless matching counted the Portal Wand as a blaze rod");
        CraftingMenu menu = openTable();
        menu.getInputGridSlots().get(4).set(new ItemStack(Items.BLAZE_ROD));
        helper.assertTrue(menu.getResultSlot().getItem().is(Items.BLAZE_POWDER), "A blaze rod in the crafting grid did not offer blaze powder");
        menu.getInputGridSlots().get(4).set(wand.copy());
        helper.assertTrue(menu.getResultSlot().getItem().isEmpty(), "The Portal Wand in the crafting grid offered a result");
        clearGrid(menu);
        player.closeContainer();
    }

    // Replaces the personal door grid and removes the door skin recipe with every loader's false condition.
    private CompletableFuture<Void> enableOverridePack() {
        overridePack = server.getWorldPath(LevelResource.DATAPACK_DIR).resolve(PACK_NAME);
        Path recipes = overridePack.resolve("data/wormholes/recipe");
        try {
            Files.createDirectories(recipes);
            Files.writeString(overridePack.resolve("pack.mcmeta"), """
                {"pack": {"description": "Wormholes recipe override test", "min_format": [97, 1], "max_format": [121, 0]}}
                """);
            Files.writeString(recipes.resolve("personal_dimensional_door.json"), """
                {"type": "wormholes:door", "product": "personal_door", "pattern": ["RD"], "key": {"D": "#minecraft:doors"}, "rune": "R"}
                """);
            Files.writeString(recipes.resolve("dimensional_door_skin.json"), """
                {
                  "neoforge:conditions": [{"type": "neoforge:never"}],
                  "forge:condition": {"type": "forge:false"},
                  "fabric:load_conditions": [{"condition": "fabric:all_mods_loaded", "values": ["wormholes_absent_mod"]}],
                  "type": "wormholes:door_skin",
                  "form": "door"
                }
                """);
        } catch (IOException failure) {
            throw new UncheckedIOException("Could not write the override datapack", failure);
        }
        PackRepository packs = server.getPackRepository();
        packs.reload();
        helper.assertTrue(packs.getAvailableIds().contains(PACK_ID), "Override datapack was not discovered");
        List<String> selected = new ArrayList<>(packs.getSelectedIds());
        selected.add(PACK_ID);
        return server.reloadResources(selected);
    }

    private CompletableFuture<Void> disableOverridePack() {
        List<String> selected = new ArrayList<>(server.getPackRepository().getSelectedIds());
        selected.remove(PACK_ID);
        return server.reloadResources(selected);
    }

    private void removeOverridePack() {
        if (overridePack == null) {
            return;
        }
        try (Stream<Path> files = Files.walk(overridePack)) {
            for (Path file : files.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(file);
            }
        } catch (IOException failure) {
            throw new UncheckedIOException("Could not delete the override datapack", failure);
        }
        overridePack = null;
        server.getPackRepository().reload();
    }

    private void assertOverridden() {
        RecipeHolder<?> personal = registered(key(DoorCraftProduct.PERSONAL_DOOR));
        helper.assertTrue(personal.value() instanceof MinecraftDoorRecipes.ProductRecipe recipe && recipe.getWidth() == 2 && recipe.getHeight() == 1,
            "Override datapack did not replace the personal door grid");
        CraftingMenu menu = openTable();
        menu.getInputGridSlots().get(0).set(MinecraftPortalItems.of(runtime).wormholeRune());
        menu.getInputGridSlots().get(1).set(new ItemStack(Items.OAK_DOOR));
        ItemStack crafted = menu.getResultSlot().getItem().copy();
        clearGrid(menu);
        player.closeContainer();
        helper.assertTrue(MinecraftDoorItems.identity(crafted).filter(identity -> identity.kind() == DoorCraftProduct.PERSONAL_DOOR.kind()).isPresent(),
            "Override personal door grid did not craft a personal door");
        List<ResourceKey<Recipe<?>>> removed = List.of();
        if (loaderConditionsAvailable()) {
            helper.assertTrue(server.getRecipeManager().byKey(skinKey(DoorForm.DOOR)).isEmpty(), "Override datapack did not remove the door skin recipe");
            removed = List.of(skinKey(DoorForm.DOOR));
        }
        registered(skinKey(DoorForm.TRAPDOOR));
        registered(WAND_RECIPE);
        List<ResourceKey<Recipe<?>>> kept = new ArrayList<>(ALL_KEYS);
        kept.removeAll(removed);
        assertClientRecipes(kept, removed);
        helper.assertTrue(((ShapedRecipe) clientRecipes().get(key(DoorCraftProduct.PERSONAL_DOOR))).getWidth() == 2,
            "Recipe sync does not send the override personal door grid");
    }

    // Recipe removal by condition belongs to the loader; Fabric only has it when the resource conditions module is installed.
    private static boolean loaderConditionsAvailable() {
        for (String type : List.of("net.neoforged.neoforge.common.conditions.ICondition", "net.minecraftforge.common.crafting.conditions.ICondition",
            "net.fabricmc.fabric.api.resource.conditions.v1.ResourceCondition")) {
            try {
                Class.forName(type, false, MinecraftRecipeBookGameTest.class.getClassLoader());
                return true;
            } catch (ClassNotFoundException absent) {
                LoggerFactory.getLogger("WormholesGameTest").debug("No recipe conditions in {}", type);
            }
        }
        return false;
    }

    private void cleanup() {
        if (cleaned) {
            return;
        }
        cleaned = true;
        runtime.configuration().settings().getRecipes().pairKit.enabled = true;
        if (overridePack != null) {
            disableOverridePack().whenComplete((ignored, failure) -> removeOverridePack());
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
