package prism;

import art.arcane.wormholes.door.DoorItemIdentity;
import art.arcane.wormholes.modded.MinecraftDoorItems;
import art.arcane.wormholes.modded.MinecraftPortal;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Items;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.phys.BlockHitResult;
import java.util.UUID;
import art.arcane.wormholes.modded.WormholesModRuntime;
import art.arcane.wormholes.portal.AmbientParticleStyle;
import art.arcane.wormholes.portal.PortalType;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.NoteBlock;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

public final class PortalRoom implements ModInitializer {
    private static final BlockPos SOURCE = new BlockPos(100, 80, 100);
    private static final BlockPos EXIT = SOURCE.offset(1024, 0, 0);
    private static final BlockPos NOTE = EXIT.offset(1, 1, 2);
    private static final DustParticleOptions DUST = new DustParticleOptions(0xff00ff, 2.5f);
    private ServerPlayer player;
    private MinecraftPortal sourcePortal;
    private boolean checkedSkin;
    private boolean mining;
    private boolean denied;
    private int menuTicks;
    private int closing;
    private boolean tookItem;
    private boolean returnedItem;
    private boolean pickedUp;
    private boolean putDown;
    private boolean placed;
    private boolean filled;
    private int craftingTicks;
    private ArmorStand stand;
    private net.minecraft.world.item.ItemStack pickaxe;
    private static final BlockPos WALL = SOURCE.offset(1, 1, -1);
    private static final boolean INTERACTION = PortalRoom.class.getResource("interaction") != null;
    private static final BlockPos CONTROL = SOURCE.offset(-3, 1, -3);

    private static int drops(ServerLevel level, BlockPos pos) {
        return level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
            new net.minecraft.world.phys.AABB(pos).inflate(2)).stream().map(e -> e.getItem())
            .filter(item -> item.is(Items.COBBLESTONE)).mapToInt(item -> item.getCount()).sum();
    }

    @Override
    public void onInitialize() {
        ServerTickEvents.END_SERVER_TICK.register(this::tick);
        if (INTERACTION) {
            net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents.BEFORE.register((world, actor, pos, state, blockEntity) -> {
                if (world.dimension() == Level.NETHER && NOTE.equals(pos) && !denied) {
                    if (actor.level() != world || Math.abs(actor.getX() - 1125.5) > 0.01
                        || Math.abs(actor.getEyePosition().x - 1125.5) > 0.01 || actor.blockPosition().getX() != 1125
                        || actor.position().x != actor.getX() || actor.getBoundingBox().getCenter().x != actor.getX()
                        || actor.chunkPosition().x() != 70 || actor.getBlockX() != 1125) {
                        throw new AssertionError("Inconsistent remote player " + actor.position());
                    }
                    System.out.println("PRISM_CONTEXT actor=" + actor.position() + " eye=" + actor.getEyePosition());
                    denied = true;
                    System.out.println("PRISM_DENIED actorWorld=" + actor.level().dimension());
                    return false;
                }
                return true;
            });
        }
    }

    private void tick(MinecraftServer server) {
        ServerPlayer current = server.getPlayerList().getPlayerByName("PrismProbe");
        if (current == null || !current.connection.hasClientLoaded()) {
            return;
        }
        if (PortalRoom.class.getResource("door") != null) {
            if (player == null) {
                player = current;
                var level = server.overworld();
                for (BlockPos p : BlockPos.betweenClosed(SOURCE.offset(-3, -1, -4), SOURCE.offset(3, -1, 3))) {
                    level.setBlockAndUpdate(p, Blocks.STONE.defaultBlockState());
                }
                player.teleportTo(level, 100.5, 80, 98.2, Set.of(), 0, 0, false);
                var item = MinecraftDoorItems.door(DoorItemIdentity.publicDoor(UUID.randomUUID()), Items.BIRCH_DOOR);
                player.setItemInHand(InteractionHand.MAIN_HAND, item);
                var hit = new BlockHitResult(Vec3.atBottomCenterOf(SOURCE), Direction.UP, SOURCE.below(), false);
                if (!WormholesModRuntime.forServer(server).doors().useBlock(player, InteractionHand.MAIN_HAND, hit)) {
                    throw new IllegalStateException("Failed to place pocket door");
                }
            }
            return;
        }
        if (PortalRoom.class.getResource("benchmark") != null) {
            if (player == null) {
                player = current;
                gallery(server);
            }
            return;
        }
        ServerLevel nether = server.getLevel(Level.NETHER);
        if (current != player) {
            if (player == null) {
                WormholesModRuntime runtime = WormholesModRuntime.forServer(server);
                MinecraftPortal source = build(runtime, current, server.overworld(), SOURCE);
                sourcePortal = source;
                MinecraftPortal exit = build(runtime, current, nether, EXIT);
                if (!runtime.portals().link(current, source.getId(), exit.getId())
                    || !runtime.portals().link(current, exit.getId(), source.getId())) {
                    throw new IllegalStateException("Could not link the Prism test portals");
                }
            }
            player = current;
            denied = false;
            menuTicks = closing = 0;
            tookItem = returnedItem = pickedUp = putDown = false;
            placed = filled = false;
            craftingTicks = 0;
            stand = null;
            nether.setBlockAndUpdate(NOTE, Blocks.NOTE_BLOCK.defaultBlockState());
            nether.setBlockAndUpdate(EXIT.offset(0, 0, 3), Blocks.CAMPFIRE.defaultBlockState());
            // Cast across the dry strip and water on the return walk.
            server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set 3500");
            for (int y = 0; y < 4; y++) {
                server.overworld().setBlockAndUpdate(SOURCE.offset(3, y, -2), Blocks.BRICKS.defaultBlockState());
            }
            // On the return walk the same shallow pool should be visible from both dimensions.
            for (int x = -3; x <= 5; x++) {
                for (int z = -5; z <= -3; z++) {
                    server.overworld().setBlockAndUpdate(SOURCE.offset(x, -2, z), Blocks.PRISMARINE.defaultBlockState());
                    server.overworld().setBlockAndUpdate(SOURCE.offset(x, -1, z), Blocks.WATER.defaultBlockState());
                }
            }
            // Frame the horizon between the gold pillars. The trees at different distances
            // expose missing atmospheric perspective in the return view.
            for (BlockPos pos : BlockPos.betweenClosed(SOURCE.offset(-2, 1, -6), SOURCE.offset(4, 5, -6))) {
                server.overworld().setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
            }
            for (int distance : new int[] {20, 48, 80}) {
                int x = distance == 20 ? -5 : distance == 48 ? 9 : 0;
                BlockPos base = SOURCE.offset(x, 0, -distance);
                for (int y = 0; y < 6; y++) {
                    server.overworld().setBlockAndUpdate(base.above(y), Blocks.OAK_LOG.defaultBlockState());
                }
                for (BlockPos pos : BlockPos.betweenClosed(base.offset(-2, 6, -2), base.offset(2, 8, 2))) {
                    server.overworld().setBlockAndUpdate(pos, Blocks.OAK_LEAVES.defaultBlockState());
                }
            }
            player.teleportTo(server.overworld(), 101.5, 80, 98.7, Set.of(), 0, 0, false);
        }
        if (INTERACTION && !checkedSkin) {
            checkedSkin = true;
            var commands = server.getCommands();
            var source = player.createCommandSourceStack();
            player.setItemInHand(InteractionHand.MAIN_HAND, Items.STONE.getDefaultInstance());
            var runtime = WormholesModRuntime.forServer(server);
            runtime.useItem(player, InteractionHand.MAIN_HAND);
            commands.performPrefixedCommand(source, "wh skin");
            if (!sourcePortal.getSurfaceSkin().isEmpty()) throw new AssertionError("Main hand assigned a skin");
            player.setItemInHand(InteractionHand.OFF_HAND, new net.minecraft.world.item.ItemStack(Items.GLASS, 3));
            commands.performPrefixedCommand(source, "wh skin");
            if (!sourcePortal.getSurfaceSkin().equals("minecraft:glass") || player.getOffhandItem().getCount() != 3) {
                throw new AssertionError("Skin command ignored or consumed offhand");
            }
            player.setItemInHand(InteractionHand.MAIN_HAND, net.minecraft.world.item.ItemStack.EMPTY);
            player.setItemInHand(InteractionHand.OFF_HAND, net.minecraft.world.item.ItemStack.EMPTY);
            commands.performPrefixedCommand(source, "wh skin clear");
            if (!sourcePortal.getSurfaceSkin().isEmpty()) throw new AssertionError("Skin remained after clear");
            System.out.println("PRISM_SKIN offhand glass, empty rejected, cleared");
        }
        nether.sendParticles(DUST, 1126.5, 81.7, 103.5, 4, 0.13, 0.15, 0.13, 0.01);
        var block = nether.getBlockState(NOTE);
        if (block.is(Blocks.NOTE_BLOCK) && block.getValue(NoteBlock.NOTE) == 1 && current.level() == server.overworld()) {
            System.out.println("PRISM_REMOTE_USE " + current.position() + " -> " + NOTE);
            if (INTERACTION) {
                server.overworld().setBlockAndUpdate(CONTROL, Blocks.STONE.defaultBlockState());
                player.setItemInHand(InteractionHand.MAIN_HAND, Items.WOODEN_PICKAXE.getDefaultInstance());
                player.gameMode.destroyBlock(CONTROL);
                if (player.getMainHandItem().getDamageValue() != 1 || drops(server.overworld(), CONTROL) != 1) {
                    throw new AssertionError("Invalid local break control");
                }
                player.setItemInHand(InteractionHand.MAIN_HAND, Items.WOODEN_PICKAXE.getDefaultInstance());
                nether.setBlockAndUpdate(NOTE, Blocks.STONE.defaultBlockState());
                mining = true;
            } else {
                nether.setBlockAndUpdate(NOTE, Blocks.AIR.defaultBlockState());
            }
        } else if (mining && block.isAir()) {
            mining = false;
            if (denied && player.level() == server.overworld() && player.getMainHandItem().getDamageValue() == 1 && drops(nether, NOTE) == 1) {
                System.out.println("PRISM_REMOTE_MINE survival local=1 remote=1 durability=1 player=overworld");
                nether.setBlockAndUpdate(NOTE, Blocks.CHEST.defaultBlockState());
                ((net.minecraft.world.Container) nether.getBlockEntity(NOTE)).setItem(0, Items.EMERALD.getDefaultInstance());
            }
        } else if (INTERACTION && block.is(Blocks.CHEST)) {
            if (player.containerMenu != player.inventoryMenu) {
                var chest = (net.minecraft.world.level.block.entity.ChestBlockEntity) nether.getBlockEntity(NOTE);
                menuTicks++;
                if (menuTicks % 10 == 0) System.out.println("PRISM_OPEN tick=" + menuTicks + " count="
                    + net.minecraft.world.level.block.entity.ChestBlockEntity.getOpenCount(nether, NOTE));
                tookItem |= chest.getItem(0).isEmpty() && player.getInventory().contains(Items.EMERALD.getDefaultInstance());
                returnedItem |= tookItem && chest.getItem(0).is(Items.EMERALD) && !player.getInventory().contains(Items.EMERALD.getDefaultInstance());
                var carried = player.containerMenu.getCarried();
                pickedUp |= returnedItem && chest.getItem(0).isEmpty() && carried.is(Items.EMERALD);
                putDown |= pickedUp && chest.getItem(0).is(Items.EMERALD) && carried.isEmpty();
                if (menuTicks == 50) server.overworld().setBlockAndUpdate(WALL, Blocks.STONE.defaultBlockState());
            } else if (menuTicks >= 50 && putDown) {
                if (++closing == 1) server.overworld().setBlockAndUpdate(WALL, Blocks.AIR.defaultBlockState());
                if (closing < 17) return;
                nether.setBlockAndUpdate(NOTE, Blocks.STONE.defaultBlockState());
                player.setItemInHand(InteractionHand.OFF_HAND, Items.OAK_STAIRS.getDefaultInstance());
                System.out.println("PRISM_MENU shift-click and pickup both returned emerald, closed on occlusion ticks=" + menuTicks);
            }
        } else if (INTERACTION && menuTicks >= 50 && !placed && nether.getBlockState(NOTE.north()).is(Blocks.OAK_STAIRS)
            && player.getOffhandItem().isEmpty()) {
            placed = true;
            System.out.println("PRISM_OFFHAND " + nether.getBlockState(NOTE.north()));
            nether.setBlockAndUpdate(NOTE.north(), Blocks.AIR.defaultBlockState());
            nether.setBlockAndUpdate(NOTE, Blocks.AIR.defaultBlockState());
            stand = new ArmorStand(nether, 1125.5, 80, 101.45);
            stand.setNoGravity(true);
            nether.addFreshEntity(stand);
            pickaxe = player.getMainHandItem();
            player.setItemInHand(InteractionHand.MAIN_HAND, Items.IRON_HELMET.getDefaultInstance());
        } else if (stand != null && stand.getItemBySlot(EquipmentSlot.HEAD).is(Items.IRON_HELMET)
            && player.getMainHandItem().isEmpty() && player.level() == server.overworld()) {
            System.out.println("PRISM_ENTITY equipped once");
            nether.setBlockAndUpdate(NOTE, Blocks.EMERALD_BLOCK.defaultBlockState());
            player.getInventory().setItem(2, Items.EMERALD_BLOCK.getDefaultInstance());
            stand.discard();
            stand = null;
        } else if (placed && block.is(Blocks.EMERALD_BLOCK) && player.getMainHandItem().is(Items.EMERALD_BLOCK)) {
            if (player.getInventory().getSelectedSlot() != 2 || player.getX() != 101.5 || player.level() != server.overworld()) {
                throw new AssertionError("Wrong slot or leaked portal context");
            }
            System.out.println("PRISM_PICK survival selected slot 2 actor=" + player.position());
            player.setItemInHand(InteractionHand.MAIN_HAND, Items.BUCKET.getDefaultInstance());
            nether.setBlockAndUpdate(NOTE, Blocks.STONE.defaultBlockState());
            nether.setBlock(NOTE.north(), Blocks.LAVA.defaultBlockState(),
                net.minecraft.world.level.block.Block.UPDATE_CLIENTS | net.minecraft.world.level.block.Block.UPDATE_SKIP_ON_PLACE);
        } else if (placed && !filled && block.is(Blocks.STONE) && player.getMainHandItem().is(Items.LAVA_BUCKET)
            && nether.getBlockState(NOTE.north()).isAir()) {
            filled = true;
            System.out.println("PRISM_FILL picked up lava in front of stone");
        } else if (filled && block.is(Blocks.STONE) && player.getMainHandItem().is(Items.BUCKET)
            && nether.getBlockState(NOTE.north()).is(Blocks.LAVA)) {
            System.out.println("PRISM_EMPTY placed lava against stone");
            nether.setBlockAndUpdate(NOTE.north(), Blocks.AIR.defaultBlockState());
            nether.setBlockAndUpdate(NOTE, Blocks.CRAFTING_TABLE.defaultBlockState());
            player.setItemInHand(InteractionHand.MAIN_HAND, pickaxe);
        } else if (filled && block.is(Blocks.CRAFTING_TABLE)) {
            if (player.containerMenu instanceof net.minecraft.world.inventory.CraftingMenu) {
                if (++craftingTicks == 20) player.closeContainer();
            } else if (craftingTicks == 20) {
                System.out.println("PRISM_CRAFTING table open for 20 ticks");
                nether.setBlockAndUpdate(NOTE, Blocks.AIR.defaultBlockState());
            }
        }
    }

    private void gallery(MinecraftServer server) {
        var runtime = WormholesModRuntime.forServer(server);
        var level = server.overworld();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set 3500");
        for (int i = -1; i <= 1; i++) {
            BlockPos foot = SOURCE.offset(i * 5, 0, 0);
            BlockPos exit = SOURCE.offset(64 + i * 20, 0, 0);
            var source = build(runtime, player, level, foot);
            var target = build(runtime, player, level, exit);
            if (!runtime.portals().link(player, source.getId(), target.getId())) {
                throw new IllegalStateException("Could not link portal " + i);
            }
            if (PortalRoom.class.getResource("open-sky") != null) {
                for (int side : new int[]{-6, 6}) {
                    for (BlockPos p : BlockPos.betweenClosed(exit.offset(-4, 0, side), exit.offset(6, 5, side))) {
                        level.setBlockAndUpdate(p, Blocks.AIR.defaultBlockState());
                    }
                }
            }
            var pillar = i == 0 ? Blocks.REDSTONE_BLOCK : i < 0 ? Blocks.EMERALD_BLOCK : Blocks.LAPIS_BLOCK;
            for (int side : new int[]{-1, 1}) {
                for (int y = 0; y < 3; y++) {
                    level.setBlockAndUpdate(exit.offset(1 + side * i * 2, y, side * 2), pillar.defaultBlockState());
                }
                level.setBlockAndUpdate(exit.offset(2, 0, side * 3), Blocks.SEA_LANTERN.defaultBlockState());
            }
        }
        player.teleportTo(level, 101.5, 80, 98.9, Set.of(), 180, 0, false);
    }

    private static MinecraftPortal build(WormholesModRuntime runtime, ServerPlayer player, ServerLevel level, BlockPos foot) {
        var floor = level == runtime.server().overworld() ? Blocks.STONE : Blocks.DIAMOND_BLOCK;
        List<BlockPos> cells = new ArrayList<>();
        for (BlockPos pos : BlockPos.betweenClosed(foot.offset(-4, -1, -6), foot.offset(6, 5, 6))) {
            int z = pos.getZ() - foot.getZ();
            var block = pos.getY() < foot.getY() ? floor : Math.abs(z) == 6 ? Blocks.GOLD_BLOCK : Blocks.AIR;
            // The flat-world preset still generates Nether lava springs beside and above the test room.
            if (level.dimension() == Level.NETHER && (Math.abs(pos.getX() - foot.getX() - 1) == 5 || pos.getY() == foot.getY() + 5)) {
                block = Blocks.NETHERRACK;
            }
            level.setBlockAndUpdate(pos, block.defaultBlockState());
        }
        for (int x = 0; x < 3; x++) {
            for (int y = 0; y < 3; y++) {
                cells.add(foot.offset(x, y, 0));
            }
        }
        MinecraftPortal portal = runtime.portals().create(player.getUUID(), level, cells, PortalType.PORTAL, new Vec3(0, 0, -1));
        portal.setAmbientStyle(AmbientParticleStyle.OFF);
        return portal;
    }
}
