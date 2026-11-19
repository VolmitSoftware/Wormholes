package art.arcane.wormholes.modded;

import art.arcane.wormholes.door.DoorForm;
import art.arcane.wormholes.door.DoorItemIdentity;
import art.arcane.wormholes.portal.PortalType;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import io.netty.buffer.Unpooled;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

public final class MinecraftInteractionGameTest {
    private final GameTestHelper helper;
    private final WormholesModRuntime runtime = WormholesGameTests.RUNTIME;
    private final BlockPos first = new BlockPos(128, 80, 128);
    private final BlockPos last = first.offset(1, 2, 0);
    private final BlockPos door = first.offset(5, 0, 0);
    private final CompletableFuture<Boolean> result = new CompletableFuture<>();
    private MinecraftGameTestPlayer connection;
    private AutoCloseable permissions;
    private static final int MENU_OPEN_TICKS = 1;
    private UUID portalId;
    private DoorItemIdentity boundDoor;
    private int sequence;

    public MinecraftInteractionGameTest(GameTestHelper helper) {
        this.helper = helper;
    }

    public CompletableFuture<Boolean> run() {
        try {
            connection = MinecraftGameTestPlayer.connect(runtime, helper.getLevel(), "interaction");
            ServerPlayer player = connection.player();
            player.setGameMode(GameType.CREATIVE);
            permissions = runtime.access().register((actor, node) -> actor != player ? MinecraftAccessService.Decision.UNSET
                : node.equals("wormholes.admin") ? MinecraftAccessService.Decision.DENY : MinecraftAccessService.Decision.ALLOW);
            for (int x = -2; x < 9; x++) {
                for (int y = -1; y < 5; y++) {
                    for (int z = -5; z < 3; z++) {
                        player.level().setBlock(first.offset(x, y, z), y == -1 ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                    }
                }
            }
            aim(player, first);
            helper.startSequence()
                .thenExecute(() -> give(player))
                .thenExecute(() -> select(player))
                .thenIdle(1)
                .thenExecute(() -> heldSwing(player))
                .thenIdle(1)
                .thenExecute(() -> heldSwing(player))
                .thenIdle(4)
                .thenExecute(() -> airBuild(player))
                .thenIdle(4)
                .thenExecute(() -> leftMenu(player))
                .thenIdle(MENU_OPEN_TICKS)
                .thenExecute(() -> menu(player, "Air left click"))
                .thenIdle(4)
                .thenExecute(() -> offhandUse(player))
                .thenIdle(MENU_OPEN_TICKS)
                .thenExecute(() -> rightMenu(player))
                .thenIdle(MENU_OPEN_TICKS)
                .thenExecute(() -> rightFollowup(player))
                .thenIdle(MENU_OPEN_TICKS)
                .thenExecute(() -> entityMenu(player))
                .thenIdle(MENU_OPEN_TICKS)
                .thenExecute(() -> menu(player, "Private projected entity click"))
                .thenIdle(4)
                .thenExecute(() -> frameMenu(player))
                .thenIdle(MENU_OPEN_TICKS)
                .thenExecute(() -> menu(player, "Sneaking empty-hand frame click"))
                .thenIdle(4)
                .thenExecute(() -> denied(player))
                .thenIdle(MENU_OPEN_TICKS)
                .thenExecute(() -> occluded(player))
                .thenIdle(MENU_OPEN_TICKS)
                .thenExecute(() -> occlusionChecked(player))
                .thenExecute(() -> {
                    player.setItemInHand(InteractionHand.MAIN_HAND, MinecraftDoorItems.pairKit(DoorForm.DOOR));
                    useAir(player, InteractionHand.MAIN_HAND);
                })
                .thenWaitUntil(() -> helper.assertTrue(findDoor(player) != null, "Packet kit use did not yield bound doors"))
                .thenExecute(() -> placeDoor(player))
                .thenWaitUntil(() -> helper.assertTrue(runtime.doors().state().findEndpointByItem(boundDoor.itemId()).isPresent()
                    && !player.level().getBlockState(door).isAir() && !player.level().getBlockState(door.above()).isAir(), "Packet door placement did not persist and apply"))
                .thenExecute(() -> {
                    player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                    attack(player, door.above());
                })
                .thenWaitUntil(() -> helper.assertTrue(runtime.doors().state().findEndpointByItem(boundDoor.itemId()).isEmpty()
                    && player.level().getBlockState(door).isAir() && player.level().getBlockState(door.above()).isAir(), "Creative upper door break did not remove endpoint and apply block cleanup"))
                .thenExecute(() -> {
                    long drops = player.level().getEntitiesOfClass(ItemEntity.class, new AABB(door).inflate(2)).stream()
                        .filter(entity -> MinecraftDoorItems.identity(entity.getItem()).filter(boundDoor::equals).isPresent()).count();
                    helper.assertTrue(drops == 1, "Creative break did not return exactly one identity-preserving door");
                    helper.assertTrue(player.level().getBlockState(door).isAir() && player.level().getBlockState(door.above()).isAir(), "Creative door break retained a physical half");
                    LoggerFactory.getLogger("WormholesGameTest").info("WORMHOLES_GAME_TEST_PASS interaction_runtime production_callbacks packet_selection creative_cancel punch_dedup held_swing wand_command air_build air_menu entity_menu frame_menu offhand_guard permission_guard obstruction_guard creative_bound_item");
                    result.complete(true);
                });
            runtime.schedule(() -> result.completeExceptionally(new IllegalStateException("Packet interaction test timed out")), 1150);
            return result.whenCompleteAsync((value, failure) -> close(), runtime.server());
        } catch (Exception failure) {
            close();
            return CompletableFuture.failedFuture(failure);
        }
    }

    private void select(ServerPlayer player) {
        player.setItemInHand(InteractionHand.MAIN_HAND, MinecraftPortalItems.of(runtime).wand());
        player.level().setBlock(first, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
        player.level().setBlock(last, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
        attack(player, first);
        MinecraftGameTestAccess.punch(player);
        helper.assertTrue(player.level().getBlockState(first).is(Blocks.STONE), "Creative wand selection broke the first corner");
        helper.assertTrue(runtime.portals().at(player.serverLevel(), first) == null, "Block attack plus punch built before second corner");
        useBlock(player, last, Direction.NORTH);
        MinecraftGameTestAccess.punch(player);
        helper.assertTrue(runtime.portals().at(player.serverLevel(), first) == null, "Second-corner punch prematurely built selection");
        MinecraftGameTestAccess.punch(player);
        helper.assertTrue(runtime.portals().at(player.serverLevel(), first) == null, "Repeated swing from the selecting click built selection");
        helper.assertTrue(connection.messages().stream().anyMatch(message -> message.getString().startsWith("Selected 6 blocks.")),
            "Packet selection did not complete: " + connection.messages().stream().map(message -> message.getString()).toList()
                + "; outbound=" + connection.channel().outboundMessages().stream().map(packet -> packet.getClass().getSimpleName()).distinct().toList());
        player.level().setBlock(first, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        player.level().setBlock(last, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
    }

    private void give(ServerPlayer player) {
        player.getInventory().clearContent();
        for (int slot = 1; slot < Inventory.getSelectionSize(); slot++) {
            player.getInventory().setItem(slot, new ItemStack(Items.STONE));
        }
        runtime.server().getCommands().performPrefixedCommand(player.createCommandSourceStack(), "wormholes wand");
        int wand = -1;
        int rune = -1;
        for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) {
            ItemStack item = player.getInventory().getItem(slot);
            wand = MinecraftPortalTools.isWand(item) ? slot : wand;
            rune = MinecraftPortalConstruction.runeType(item).filter(type -> type == PortalType.WORMHOLE).isPresent() ? slot : rune;
        }
        List<String> messages = connection.messages().stream().map(message -> message.getString()).toList();
        helper.assertTrue(wand == 0 && rune >= Inventory.getSelectionSize() && messages.contains(
                "Wormholes wand added to your hotbar, wormhole rune added to your main inventory (hotbar full)."),
            "Wand command did not report where the wand and rune went: wand=" + wand + " rune=" + rune + " messages=" + messages);
        player.getInventory().clearContent();
        ItemStack wandItem = MinecraftPortalItems.of(runtime).wand();
        Ingredient powder = runtime.server().getRecipeManager().byKey(new ResourceLocation("minecraft", "blaze_powder"))
            .orElseThrow().getIngredients().get(0);
        helper.assertTrue(powder.test(new ItemStack(Items.BLAZE_ROD)) && !powder.test(wandItem),
            "Portal Wand still matches blaze rod recipe ingredients");
    }

    private void heldSwing(ServerPlayer player) {
        aim(player, first);
        MinecraftGameTestAccess.punch(player);
        helper.assertTrue(runtime.portals().at(player.serverLevel(), first) == null, "Held swing after selecting built the selection");
    }

    private void airBuild(ServerPlayer player) {
        aim(player, first);
        MinecraftGameTestAccess.punch(player);
        MinecraftPortal portal = runtime.portals().at(player.serverLevel(), first);
        helper.assertTrue(portal != null, "Air punch at private selection did not construct portal");
        portalId = portal.getId();
        helper.assertTrue(portal.getGeometry().getBlockPositions().size() == 6, "Packet selection lost aperture cells");
    }

    private void leftMenu(ServerPlayer player) {
        aim(player, first);
        MinecraftGameTestAccess.punch(player);
    }

    private void offhandUse(ServerPlayer player) {
        useAir(player, InteractionHand.OFF_HAND);
    }

    private void rightMenu(ServerPlayer player) {
        helper.assertTrue(player.containerMenu == player.inventoryMenu, "Offhand use opened portal menu");
        useAir(player, InteractionHand.MAIN_HAND);
    }

    private void rightFollowup(ServerPlayer player) {
        menu(player, "Air right click");
        MinecraftGameTestAccess.punch(player);
    }

    private void entityMenu(ServerPlayer player) {
        helper.assertTrue(player.containerMenu == player.inventoryMenu, "Right-click followup punch reopened portal menu");
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        buffer.writeVarInt(Integer.MAX_VALUE);
        buffer.writeVarInt(2);
        buffer.writeFloat((float) Vec3.ZERO.x);
        buffer.writeFloat((float) Vec3.ZERO.y);
        buffer.writeFloat((float) Vec3.ZERO.z);
        buffer.writeEnum(InteractionHand.MAIN_HAND);
        buffer.writeBoolean(false);
        player.connection.handleInteract(new ServerboundInteractPacket(buffer));
    }

    private void frameMenu(ServerPlayer player) {
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        player.setShiftKeyDown(true);
        useBlock(player, first.below(), Direction.UP);
    }

    private void denied(ServerPlayer player) {
        player.setShiftKeyDown(false);
        MinecraftPortal portal = runtime.portals().get(portalId);
        player.setItemInHand(InteractionHand.MAIN_HAND, MinecraftPortalItems.of(runtime).wand());
        portal.setOwner(UUID.randomUUID());
        useAir(player, InteractionHand.MAIN_HAND);
    }

    private void occluded(ServerPlayer player) {
        helper.assertTrue(player.containerMenu == player.inventoryMenu, "Unauthorized wand click opened management menu");
        runtime.portals().get(portalId).setOwner(player.getUUID());
        player.level().setBlock(obstruction(), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
        useAir(player, InteractionHand.MAIN_HAND);
    }

    private void occlusionChecked(ServerPlayer player) {
        helper.assertTrue(player.containerMenu == player.inventoryMenu, "Wand clicked portal through foreground wall");
        player.level().setBlock(obstruction(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
    }

    private BlockPos obstruction() {
        return first.offset(0, 1, -1);
    }

    private void placeDoor(ServerPlayer player) {
        ItemStack item = findDoor(player);
        boundDoor = MinecraftDoorItems.identity(item).orElseThrow();
        player.setItemInHand(InteractionHand.MAIN_HAND, item.copy());
        aim(player, door);
        useBlock(player, door.below(), Direction.UP);
    }

    private ItemStack findDoor(ServerPlayer player) {
        for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) {
            ItemStack item = player.getInventory().getItem(slot);
            if (MinecraftDoorItems.identity(item).isPresent()) {
                return item;
            }
        }
        return null;
    }

    private void attack(ServerPlayer player, BlockPos position) {
        player.connection.handlePlayerAction(new ServerboundPlayerActionPacket(ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK, position, Direction.NORTH, ++sequence));
    }

    private void useBlock(ServerPlayer player, BlockPos position, Direction face) {
        Vec3 hit = Vec3.atCenterOf(position).add(face.getStepX() * 0.5, face.getStepY() * 0.5, face.getStepZ() * 0.5);
        player.connection.handleUseItemOn(new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND, new BlockHitResult(hit, face, position, false), ++sequence));
    }

    private void useAir(ServerPlayer player, InteractionHand hand) {
        player.connection.handleUseItem(new ServerboundUseItemPacket(hand, ++sequence));
    }

    private void aim(ServerPlayer player, BlockPos target) {
        player.setPos(target.getX() + 0.5, target.getY(), target.getZ() - 3);
        player.lookAt(EntityAnchorArgument.Anchor.EYES, new Vec3(target.getX() + 0.5, target.getY() + 1.5, target.getZ() + 0.5));
    }

    private void menu(ServerPlayer player, String label) {
        helper.assertTrue(player.containerMenu != player.inventoryMenu, label + " did not open portal management");
        player.closeContainer();
    }

    private void close() {
        if (portalId != null) {
            runtime.portals().remove(portalId);
        }
        if (connection != null) {
            connection.close();
        }
        if (permissions != null) {
            try {
                permissions.close();
            } catch (Exception failure) {
                throw new IllegalStateException(failure);
            }
        }
    }
}
