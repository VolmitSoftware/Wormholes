package art.arcane.wormholes.clientgametest;

import art.arcane.wormholes.modded.MinecraftDyedItems;
import art.arcane.wormholes.transit.OrientationPolicy;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Blocks changed at a remote destination while the player stands at the source must reach the client with their light, so
 * the client's light matches the server's once the player is at the destination. Markers stand in open sky in columns the
 * route only leases, and against stone in force-loaded (ticking) columns, where the server relays changes live rather than
 * resending the column. Markers cleared after the route is gone and right before the player arrives check that the arrival's
 * columns are not sent while the server's light for that change is still pending.
 */
final class RemoteRouteLight {
    private static final Logger LOGGER = LoggerFactory.getLogger("WormholesClientGameTest");
    private static final BlockPos SOURCE_MIN = new BlockPos(0, 70, 20);
    private static final BlockPos DESTINATION_MIN = new BlockPos(4600, 70, 4096);
    private static final int MARKER_HEIGHT = 80;
    private static final int TICKING_OFFSET_X = 48;
    private static final int TICKING_HEIGHT = 30;
    private static final int RELAY_TICKS = 60;
    /** Shorter than the route's forget hysteresis, so the client still holds the route's columns when the player arrives. */
    private static final int REMOVAL_TICKS = 5;
    private static final int ARRIVAL_TICKS = 60;

    private RemoteRouteLight() {
    }

    static void run(SeamlessClient client, SeamlessServer server, String label) {
        SeamlessScenario.join(client);
        SeamlessScenario.assertSeamlessNegotiated(client);
        SeamlessScenario.Route route = server.build(new SeamlessScenario.RouteSpec(Level.OVERWORLD, SOURCE_MIN, Level.OVERWORLD,
            DESTINATION_MIN, OrientationPolicy.FRAME, false));
        BlockPos ticking = DESTINATION_MIN.offset(TICKING_OFFSET_X, TICKING_HEIGHT, 0);
        BlockPos tickingLive = ticking;
        BlockPos tickingAfterRemoval = ticking.offset(3, 0, 0);
        BlockPos tickingKept = ticking.offset(6, 0, 0);
        server.computeOnServer(minecraftServer -> {
            ServerLevel level = minecraftServer.overworld();
            minecraftServer.getCommands().performPrefixedCommand(minecraftServer.createCommandSourceStack(), String.format(Locale.ROOT,
                "forceload add %d %d %d %d", ticking.getX() - 8, ticking.getZ() - 8, ticking.getX() + 16, ticking.getZ() + 8));
            for (BlockPos marker : List.of(tickingLive, tickingAfterRemoval, tickingKept)) {
                level.setBlockAndUpdate(marker.below(), Blocks.STONE.defaultBlockState());
                level.setBlockAndUpdate(marker.north(), Blocks.STONE.defaultBlockState());
                level.setBlockAndUpdate(marker.north().above(), Blocks.STONE.defaultBlockState());
            }
            return null;
        });
        server.approach(route);
        SeamlessScenario.awaitPrepared(client);
        BlockPos clearedLive = DESTINATION_MIN.offset(2, MARKER_HEIGHT, 0);
        BlockPos clearedAfterRemoval = DESTINATION_MIN.offset(-3, MARKER_HEIGHT, 0);
        BlockPos kept = DESTINATION_MIN.offset(7, MARKER_HEIGHT, 0);
        set(server, MinecraftDyedItems.concreteBlock(DyeColor.RED).defaultBlockState(), clearedLive, clearedAfterRemoval, kept, tickingLive,
            tickingAfterRemoval, tickingKept);
        client.waitTicks(RELAY_TICKS);
        set(server, Blocks.AIR.defaultBlockState(), clearedLive, tickingLive);
        client.waitTicks(RELAY_TICKS);
        server.remove(route);
        client.waitTicks(REMOVAL_TICKS);
        set(server, Blocks.AIR.defaultBlockState(), clearedAfterRemoval, tickingAfterRemoval);
        server.approachFrom(Level.OVERWORLD, new Vec3(DESTINATION_MIN.getX() + 0.5D, DESTINATION_MIN.getY(), DESTINATION_MIN.getZ() - 5.5D), 0.0F);
        client.waitFor(minecraft -> minecraft.player != null && minecraft.player.position().distanceTo(
            new Vec3(DESTINATION_MIN.getX() + 0.5D, DESTINATION_MIN.getY(), DESTINATION_MIN.getZ() - 5.5D)) < 1.0D, ARRIVAL_TICKS * 4);
        client.waitTicks(ARRIVAL_TICKS);
        List<String> mismatches = new ArrayList<>();
        for (BlockPos marker : List.of(clearedLive, clearedAfterRemoval, kept, tickingLive, tickingAfterRemoval, tickingKept)) {
            for (BlockPos cell : List.of(marker, marker.below(), marker.north(), marker.south(), marker.above())) {
                int serverSky = server.computeOnServer(minecraftServer -> minecraftServer.overworld().getBrightness(LightLayer.SKY, cell));
                int clientSky = client.computeOnClient(minecraft -> minecraft.level.getBrightness(LightLayer.SKY, cell));
                String serverBlock = server.computeOnServer(minecraftServer -> minecraftServer.overworld().getBlockState(cell).toString());
                String clientBlock = client.computeOnClient(minecraft -> minecraft.level.getBlockState(cell).toString());
                LOGGER.info("[{}] {} server sky={} {} client sky={} {}", label, cell.toShortString(), serverSky, serverBlock, clientSky, clientBlock);
                if (serverSky != clientSky || !serverBlock.equals(clientBlock)) {
                    mismatches.add(String.format(Locale.ROOT, "%s server sky=%d %s client sky=%d %s", cell.toShortString(), serverSky, serverBlock,
                        clientSky, clientBlock));
                }
            }
        }
        server.computeOnServer(minecraftServer -> {
            minecraftServer.getCommands().performPrefixedCommand(minecraftServer.createCommandSourceStack(), "forceload remove all");
            return null;
        });
        SeamlessScenario.assertTrue(mismatches.isEmpty(), "client light at the destination disagrees with the server: " + mismatches);
    }

    private static void set(SeamlessServer server, BlockState state, BlockPos... cells) {
        server.computeOnServer(minecraftServer -> {
            ServerLevel level = minecraftServer.overworld();
            for (BlockPos cell : cells) {
                level.setBlockAndUpdate(cell, state);
            }
            return null;
        });
    }
}
