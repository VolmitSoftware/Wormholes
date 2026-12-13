package art.arcane.wormholes.clientgametest;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.world.level.block.Blocks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

import static art.arcane.wormholes.clientgametest.SeamlessScenario.assertTrue;

/**
 * The lit Nether frame of {@link NetherCrossingScene} with a campfire burning two blocks in front of it and particles on,
 * as a player has them: its smoke rises between the camera and the aperture. On the presented frame of every tick the view
 * must fill the aperture around and behind the smoke; the magenta wall behind the frame ({@link NetherFrameWall}) may not
 * show through. Frames without the campfire are judged first, so a fault of the scene itself is told apart from one the
 * smoke causes. Run by name: gametest.py PortalViewNearSmoke.
 */
public final class PortalViewNearSmokeClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("WormholesClientGameTest");
    private static final int TIMEOUT_TICKS = 1200;
    private static final int SETTLE_TICKS = 60;
    private static final int WATCH_TICKS = 120;
    /** In line with the camera, two blocks before the frame, so its smoke rises across the aperture. */
    private static final BlockPos CAMPFIRE = NetherCrossingScene.FRAME.offset(1, -1, 2);

    @Override
    public void runTest(ClientGameTestContext context) {
        ClientViewTestConfig.enableSeamless(true);
        boolean hidden = context.computeOnClient(minecraft -> ClientGui.hudHidden(minecraft));
        List<String> failures = new ArrayList<>();
        try (TestSingleplayerContext world = context.worldBuilder().adjustSettings(settings -> settings.setAllowCommands(true)).create()) {
            FabricSeamlessClient client = new FabricSeamlessClient(context, FabricConnection.of(world));
            SeamlessScenario.join(client);
            SeamlessScenario.assertSeamlessNegotiated(client);
            NetherCrossingScene.options(context);
            NetherCrossingScene.build(client, world);
            world.getServer().runOnServer(server -> NetherFrameWall.build(server.overworld()));
            client.waitFor(minecraft -> PortalViewFixture.drawsView(minecraft, NetherCrossingScene.NETHER), TIMEOUT_TICKS);
            client.runOnClient(minecraft -> minecraft.options.particles().set(ParticleStatus.ALL));
            client.waitTicks(SETTLE_TICKS);
            watch(client, "clear", failures);

            world.getServer().runOnServer(server -> server.overworld().setBlockAndUpdate(CAMPFIRE, Blocks.CAMPFIRE.defaultBlockState()));
            client.waitFor(minecraft -> minecraft.level.getBlockState(CAMPFIRE).is(Blocks.CAMPFIRE), TIMEOUT_TICKS);
            client.waitTicks(SETTLE_TICKS);
            watch(client, "near-smoke", failures);
        } finally {
            context.runOnClient(minecraft -> {
                if (ClientGui.hudHidden(minecraft) != hidden) {
                    ClientGui.toggleHud(minecraft);
                }
            });
            context.restoreDefaultGameOptions();
        }
        assertTrue(failures.isEmpty(), "the view did not reach the presented frame: " + String.join("; ", failures));
        System.out.println("WORMHOLES_VIEW_NEAR_SMOKE_PASS");
    }

    private static void watch(FabricSeamlessClient client, String phase, List<String> failures) {
        int lost = 0;
        int offScreen = 0;
        PresentedAperture.Count worst = null;
        for (int tick = 0; tick < WATCH_TICKS; tick++) {
            client.waitTicks(1);
            PresentedAperture.Count count = NetherFrameWall.presented(client);
            if (count.samples() == 0) {
                offScreen++;
            } else if (NetherFrameWall.lost(count)) {
                lost++;
                if (worst == null || count.matched() > worst.matched()) {
                    worst = count;
                }
            }
        }
        LOGGER.info("WORMHOLES_VIEW_NEAR_SMOKE phase={} ticks={} presentedLost={} offScreen={} worst={}", phase, WATCH_TICKS, lost, offScreen,
            worst == null ? "none" : worst.matched() + "/" + worst.samples() + " box " + worst.box());
        if (lost > 0) {
            failures.add(phase + ": the presented frame showed the wall through the aperture on " + lost + " of " + WATCH_TICKS
                + " ticks (worst " + worst.matched() + " of " + worst.samples() + " pixels, box " + worst.box() + ")");
        }
        if (offScreen > 0) {
            failures.add(phase + ": the aperture was off screen on " + offScreen + " of " + WATCH_TICKS + " ticks");
        }
    }
}
