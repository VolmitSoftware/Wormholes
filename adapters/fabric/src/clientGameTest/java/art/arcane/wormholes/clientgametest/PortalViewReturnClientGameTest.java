package art.arcane.wormholes.clientgametest;

import art.arcane.wormholes.modded.client.menu.ClientScreens;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Set;

import static art.arcane.wormholes.clientgametest.SeamlessScenario.assertTrue;

/**
 * Comes back from the Nether to the lit Nether frame of {@link NetherCrossingScene} while the server is too busy to sample
 * any destination environment for several seconds, as it is while a shader pack compiles a dimension's pipeline on a
 * loaded machine. Once the server catches up, the frame's view must come back and cover its aperture on the presented
 * frame, with the magenta wall of {@link NetherFrameWall} behind it.
 */
public final class PortalViewReturnClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("WormholesClientGameTest");
    private static final Vec3 AWAY_IN_NETHER = new Vec3(200.5D, 100.0D, 200.5D);
    private static final int TIMEOUT_TICKS = 1200;
    /** Eight seconds of a server that runs no destination environment sample. */
    private static final int STALL_TICKS = 160;
    /** Generous for the slowest retry after a failed capture, on a loaded machine. */
    private static final int RETURN_TICKS = 900;
    private static final int STEADY_TICKS = 40;

    @Override
    public void runTest(ClientGameTestContext context) {
        ClientViewTestConfig.enableSeamless(true);
        boolean hidden = context.computeOnClient(minecraft -> ClientGui.hudHidden(minecraft));
        try (TestSingleplayerContext world = context.worldBuilder().adjustSettings(settings -> settings.setAllowCommands(true)).create()) {
            FabricSeamlessClient client = new FabricSeamlessClient(context, FabricConnection.of(world));
            SeamlessScenario.join(client);
            SeamlessScenario.assertSeamlessNegotiated(client);
            NetherCrossingScene.options(context);
            NetherCrossingScene.build(client, world);
            world.getServer().runOnServer(server -> {
                NetherFrameWall.build(server.overworld());
                ServerLevel nether = server.getLevel(Level.NETHER);
                BlockPos floor = BlockPos.containing(AWAY_IN_NETHER).below();
                for (BlockPos cell : BlockPos.betweenClosed(floor.offset(-1, 0, -1), floor.offset(1, 3, 1))) {
                    nether.setBlockAndUpdate(cell, cell.getY() == floor.getY() ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState());
                }
            });
            faceFrame(client, world);
            int shown = awaitShown(client, "before the trip", TIMEOUT_TICKS);
            LOGGER.info("WORMHOLES_VIEW_RETURN phase=before ticks={}", shown);

            EnvironmentCaptureStall.arm();
            try {
                teleport(world, Level.NETHER, AWAY_IN_NETHER);
                client.waitFor(minecraft -> minecraft.level != null && minecraft.level.dimension() == Level.NETHER, TIMEOUT_TICKS);
                client.waitTicks(30);
                teleport(world, Level.OVERWORLD, NetherCrossingScene.FRONT);
                client.waitFor(minecraft -> minecraft.level != null && minecraft.level.dimension() == Level.OVERWORLD
                    && ClientScreens.current() == null, TIMEOUT_TICKS);
                client.lookAt(180.0F, 0.0F);
                client.waitTicks(STALL_TICKS);
            } finally {
                world.getServer().runOnServer(server -> EnvironmentCaptureStall.release());
            }
            int stalled = EnvironmentCaptureStall.stalled();
            assertTrue(stalled > 0, "no destination environment sample was due during the trip, so none was held back");
            NetherFrameWall.presented(client, "view-return-stalled");

            int returned = awaitShown(client, "after " + stalled + " destination environment samples were held back", RETURN_TICKS);
            NetherFrameWall.presented(client, "view-return-back");
            for (int tick = 0; tick < STEADY_TICKS; tick++) {
                client.waitTicks(1);
                PresentedAperture.Count count = NetherFrameWall.presented(client);
                assertTrue(count.samples() > 0 && !NetherFrameWall.lost(count), "the Nether frame's view was lost again " + tick
                    + " ticks after it came back (" + count.matched() + " of " + count.samples() + " aperture pixels show the wall)");
            }
            LOGGER.info("WORMHOLES_VIEW_RETURN_PASS stalled={} returnedAfterTicks={}", stalled, returned);
        } finally {
            EnvironmentCaptureStall.disarm();
            context.runOnClient(minecraft -> {
                if (ClientGui.hudHidden(minecraft) != hidden) {
                    ClientGui.toggleHud(minecraft);
                }
            });
            context.restoreDefaultGameOptions();
        }
    }

    private static void faceFrame(FabricSeamlessClient client, TestSingleplayerContext world) {
        teleport(world, Level.OVERWORLD, NetherCrossingScene.FRONT);
        client.lookAt(180.0F, 0.0F);
        client.waitFor(minecraft -> PortalViewFixture.drawsView(minecraft, NetherCrossingScene.NETHER), TIMEOUT_TICKS);
    }

    /** Ticks until the presented frame shows the Nether frame's view over its whole aperture; fails after {@code limit}. */
    private static int awaitShown(FabricSeamlessClient client, String when, int limit) {
        PresentedAperture.Count last = null;
        for (int tick = 0; tick < limit; tick++) {
            client.waitTicks(1);
            last = NetherFrameWall.presented(client);
            if (last.samples() > 0 && !NetherFrameWall.lost(last)) {
                return tick;
            }
        }
        throw new AssertionError("the Nether frame's view never covered its aperture " + when + " within " + limit + " ticks (last: "
            + (last == null ? "none" : last.matched() + " of " + last.samples() + " aperture pixels show the wall") + ")");
    }

    private static void teleport(TestSingleplayerContext world, ResourceKey<Level> dimension, Vec3 position) {
        world.getServer().runOnServer(server -> {
            ServerPlayer player = FabricConnection.of(world).getServerPlayer();
            player.getAbilities().flying = false;
            player.onUpdateAbilities();
            player.teleportTo(server.getLevel(dimension), position.x, position.y, position.z, Set.of(), 180.0F, 0.0F, false);
            player.setDeltaMovement(Vec3.ZERO);
        });
    }
}
