package art.arcane.wormholes.clientgametest;

import art.arcane.wormholes.modded.MinecraftPortal;
import art.arcane.wormholes.modded.WormholesModRuntime;
import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.client.render.stencil.PortalView;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import art.arcane.wormholes.portal.PortalType;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static art.arcane.wormholes.clientgametest.NativeClientViewAssertions.cells;
import static art.arcane.wormholes.clientgametest.NativeClientViewAssertions.runtime;

/**
 * Leaves the lit Nether frame of {@link NetherCrossingScene}, with three Overworld portals beside it, for a place far
 * enough away in the same dimension that their chunks unload, then comes back: the frame's view must be current again and
 * cover its aperture on the presented frame, with the magenta wall of {@link NetherFrameWall} behind it.
 */
public final class PortalViewFarReturnClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("WormholesClientGameTest");
    private static final Vec3 STAND = NetherCrossingScene.FRONT.add(0.0D, 0.0D, 6.0D);
    private static final BlockPos PAIR_FIRST = new BlockPos(-8, 90, 0);
    private static final BlockPos PAIR_SECOND = new BlockPos(6, 90, 0);
    private static final BlockPos FAR_SOURCE = new BlockPos(-14, 90, 0);
    private static final BlockPos FAR_DESTINATION = new BlockPos(40, 90, 40);
    private static final Vec3 AWAY = new Vec3(4000.5D, 120.0D, 4000.5D);
    private static final int TIMEOUT_TICKS = 1200;
    private static final int AWAY_TICKS = 60;
    private static final int RETURN_TICKS = 2400;
    private static final int TRIPS = 2;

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
            world.getServer().runOnServer(PortalViewFarReturnClientGameTest::portals);
            teleport(world, STAND);
            client.lookAt(180.0F, 0.0F);
            int shown = awaitShown(client, "before leaving", TIMEOUT_TICKS);
            LOGGER.info("WORMHOLES_VIEW_FAR_RETURN trip=0 shownAfterTicks={} current={}", shown, current(client));
            for (int trip = 1; trip <= TRIPS; trip++) {
                teleport(world, AWAY);
                client.waitFor(minecraft -> minecraft.player != null && minecraft.player.position().distanceTo(AWAY) < 1.0D, TIMEOUT_TICKS);
                client.waitTicks(AWAY_TICKS);
                teleport(world, STAND);
                client.waitFor(minecraft -> minecraft.player != null && minecraft.player.position().distanceTo(STAND) < 1.0D,
                    TIMEOUT_TICKS);
                client.lookAt(180.0F, 0.0F);
                int returned = awaitShown(client, "after trip " + trip + " to " + AWAY, RETURN_TICKS);
                LOGGER.info("WORMHOLES_VIEW_FAR_RETURN trip={} shownAfterTicks={} current={}", trip, returned, current(client));
            }
            LOGGER.info("WORMHOLES_VIEW_FAR_RETURN_PASS");
        } finally {
            context.runOnClient(minecraft -> {
                if (ClientGui.hudHidden(minecraft) != hidden) {
                    ClientGui.toggleHud(minecraft);
                }
            });
            context.restoreDefaultGameOptions();
        }
    }

    /** Ticks until the Nether view is current and the presented frame shows it over the whole aperture; fails after {@code limit}. */
    private static int awaitShown(FabricSeamlessClient client, String when, int limit) {
        PresentedAperture.Count last = null;
        boolean drawn = false;
        for (int tick = 0; tick < limit; tick++) {
            client.waitTicks(1);
            drawn = client.computeOnClient(minecraft -> PortalViewFixture.drawsView(minecraft, NetherCrossingScene.NETHER));
            last = NetherFrameWall.presented(client);
            if (drawn && last.samples() > 0 && !NetherFrameWall.lost(last)) {
                return tick;
            }
        }
        NetherFrameWall.presented(client, "view-far-return-lost");
        throw new AssertionError("the Nether frame's view did not come back " + when + " within " + limit + " ticks (drawn=" + drawn + ", "
            + (last == null ? "no frame" : last.matched() + " of " + last.samples() + " aperture pixels show the wall") + ", current "
            + current(client) + ")");
    }

    /** The magenta wall behind the frame, and beside it a pair of Overworld portals and one to a farther Overworld place. */
    private static void portals(MinecraftServer server) {
        ServerLevel overworld = server.overworld();
        ServerPlayer player = server.getPlayerList().getPlayers().getFirst();
        NetherFrameWall.build(overworld);
        for (BlockPos cell : BlockPos.betweenClosed(new BlockPos(-18, 89, -4), new BlockPos(17, 89, 7))) {
            if (!overworld.getBlockState(cell).is(Blocks.OBSIDIAN)) {
                overworld.setBlockAndUpdate(cell, Blocks.STONE.defaultBlockState());
            }
        }
        PortalViewFixture.fill(overworld, new BlockPos(-18, 90, -4), 36, 6, 1, Blocks.AIR.defaultBlockState());
        PortalViewFixture.fill(overworld, FAR_DESTINATION.offset(-4, -1, -4), 10, 1, 10, Blocks.STONE.defaultBlockState());
        PortalViewFixture.fill(overworld, FAR_DESTINATION.offset(-4, 0, -4), 10, 5, 10, Blocks.AIR.defaultBlockState());
        WormholesModRuntime runtime = runtime(server);
        Vec3 facing = new Vec3(0, 0, 1);
        MinecraftPortal first = runtime.portals().create(player.getUUID(), overworld, cells(PAIR_FIRST), PortalType.PORTAL, facing);
        MinecraftPortal second = runtime.portals().create(player.getUUID(), overworld, cells(PAIR_SECOND), PortalType.PORTAL, facing);
        runtime.nexus().pair(player, first, second, true);
        MinecraftPortal source = runtime.portals().create(player.getUUID(), overworld, cells(FAR_SOURCE), PortalType.PORTAL, facing);
        MinecraftPortal destination = runtime.portals().create(player.getUUID(), overworld, cells(FAR_DESTINATION), PortalType.PORTAL, facing);
        runtime.nexus().pair(player, source, destination, true);
    }

    private static List<String> current(FabricSeamlessClient client) {
        return client.computeOnClient(minecraft -> {
            List<String> views = new ArrayList<>();
            for (PortalView view : WormholesClient.instance().portalViews().current()) {
                views.add(view.kind() + "->" + view.destination().dimension().identifier() + "@" + view.surface().planePoint());
            }
            return views;
        });
    }

    private static void teleport(TestSingleplayerContext world, Vec3 position) {
        world.getServer().runOnServer(server -> {
            ServerPlayer player = FabricConnection.of(world).getServerPlayer();
            player.getAbilities().flying = true;
            player.onUpdateAbilities();
            player.teleportTo(server.overworld(), position.x, position.y, position.z, Set.of(), 180.0F, 0.0F, false);
            player.setDeltaMovement(Vec3.ZERO);
        });
    }
}
