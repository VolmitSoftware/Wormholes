package prism;

import art.arcane.wormholes.door.DoorItemIdentity;
import art.arcane.wormholes.modded.MinecraftDoorItems;
import art.arcane.wormholes.modded.MinecraftPortal;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Items;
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

    @Override
    public void onInitialize() {
        ServerTickEvents.END_SERVER_TICK.register(this::tick);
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
                MinecraftPortal exit = build(runtime, current, nether, EXIT);
                if (!runtime.portals().link(current, source.getId(), exit.getId())
                    || !runtime.portals().link(current, exit.getId(), source.getId())) {
                    throw new IllegalStateException("Could not link the Prism test portals");
                }
            }
            player = current;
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
        nether.sendParticles(DUST, 1126.5, 81.7, 103.5, 4, 0.13, 0.15, 0.13, 0.01);
        var block = nether.getBlockState(NOTE);
        if (block.is(Blocks.NOTE_BLOCK) && block.getValue(NoteBlock.NOTE) == 1 && current.level() == server.overworld()) {
            System.out.println("PRISM_REMOTE_USE " + current.position() + " -> " + NOTE);
            // Expose the gold wall only after a real use. The client waits for the corresponding block update.
            nether.setBlockAndUpdate(NOTE, Blocks.AIR.defaultBlockState());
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
