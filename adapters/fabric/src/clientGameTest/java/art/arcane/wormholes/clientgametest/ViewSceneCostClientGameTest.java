package art.arcane.wormholes.clientgametest;

import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.client.render.stencil.PortalBackends;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import static art.arcane.wormholes.clientgametest.StreamedProjectionBenchClientGameTest.EYE_HEIGHT;
import static art.arcane.wormholes.clientgametest.StreamedProjectionBenchClientGameTest.FOV;
import static art.arcane.wormholes.clientgametest.StreamedProjectionBenchClientGameTest.SOURCE_Y;
import static art.arcane.wormholes.clientgametest.StreamedProjectionBenchClientGameTest.SOURCE_Z;
import static art.arcane.wormholes.clientgametest.StreamedProjectionBenchClientGameTest.TIMEOUT_TICKS;

/**
 * GPU and render-thread CPU per frame of getting plain views into a shader pack's image (see {@link ViewSceneCostTap}) with
 * 1, 4 and 16 apertures on screen, the streamed bench's wall of portals. Three rounds of 240 frames per count; reports mean
 * and worst. Measures only. Run by name: gametest.py ViewSceneCost.
 */
public final class ViewSceneCostClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("WormholesClientGameTest");
    private static final String LINE = "WORMHOLES_VIEW_SCENE_COST";
    private static final List<Integer> COUNTS = List.of(1, 4, 16);
    private static final int FRAMES = 240;
    private static final int ROUNDS = 3;

    @Override
    public void runTest(ClientGameTestContext context) {
        int largest = 16;
        double distance = StreamedProjectionBenchClientGameTest.cameraDistance(largest);
        Vec3 eye = new Vec3(0.5D, SOURCE_Y + StreamedProjectionBenchClientGameTest.gridHeight(largest) / 2.0D, SOURCE_Z + 0.5D + distance);
        ClientViewTestConfig.enableSeamless(false);
        try (TestSingleplayerContext singleplayer = context.worldBuilder().create()) {
            FabricConnection connection = FabricConnection.of(singleplayer);
            connection.waitForChunksDownload();
            context.waitFor(minecraft -> WormholesClient.instance() != null && WormholesClient.instance().session().active(), TIMEOUT_TICKS);
            TestServerContext server = singleplayer.getServer();
            ServerPlayer player = server.computeOnServer(minecraftServer -> connection.getServerPlayer());
            server.runOnServer(minecraftServer -> StreamedProjectionBenchClientGameTest.world(minecraftServer, largest, false));
            context.runOnClient(minecraft -> {
                minecraft.options.setCameraType(CameraType.FIRST_PERSON);
                minecraft.options.bobView().set(false);
                minecraft.options.fov().set(FOV);
                if (!ClientGui.hudHidden(minecraft)) {
                    ClientGui.toggleHud(minecraft);
                }
            });
            server.runOnServer(minecraftServer -> {
                player.setGameMode(GameType.CREATIVE);
                player.getAbilities().mayfly = true;
                player.getAbilities().flying = true;
                player.onUpdateAbilities();
                player.teleportTo(minecraftServer.overworld(), eye.x, eye.y - EYE_HEIGHT, eye.z, Set.of(), 180.0F, 0.0F, false);
                player.setDeltaMovement(Vec3.ZERO);
            });
            context.waitFor(minecraft -> minecraft.player.position().distanceTo(new Vec3(eye.x, eye.y - EYE_HEIGHT, eye.z)) < 0.05D, TIMEOUT_TICKS);
            context.getInput().lookAt(180.0F, 0.0F);
            connection.waitForChunksRender();
            LOGGER.info("{} environment path={}", LINE, context.computeOnClient(minecraft -> PortalBackends.decision().describe()));
            for (int count : COUNTS) {
                List<UUID> portals = server.computeOnServer(minecraftServer -> StreamedProjectionBenchClientGameTest.build(minecraftServer, player, count, largest, false));
                StreamedProjectionBenchClientGameTest.Settle settle = StreamedProjectionBenchClientGameTest.settle(context, count, 6000);
                for (int round = 0; round < ROUNDS; round++) {
                    context.runOnClient(minecraft -> ViewSceneCostTap.start());
                    context.waitTicks(FRAMES);
                    context.runOnClient(minecraft -> ViewSceneCostTap.stop());
                    context.waitTicks(10);
                    List<long[]> samples = context.computeOnClient(minecraft -> ViewSceneCostTap.samples());
                    LOGGER.info(String.format(Locale.ROOT, "%s n=%d round=%d settled=%s drawn=%d frames=%d sceneGpu=%s compositeGpu=%s sceneCpu=%s compositeCpu=%s depthGpu=%s depthCpu=%s",
                        LINE, count, round, settle.settled(), settle.drawn(), samples.size(), stat(samples, 0), stat(samples, 1), stat(samples, 2), stat(samples, 3),
                        stat(samples, 4), stat(samples, 5)));
                }
                server.runOnServer(minecraftServer -> StreamedProjectionBenchClientGameTest.remove(minecraftServer, player, portals));
                context.waitTicks(40);
            }
        }
        System.out.println("WORMHOLES_VIEW_SCENE_COST_DONE");
    }

    /** Mean and worst in microseconds over the frames that made the call, with how many did. */
    private static String stat(List<long[]> samples, int column) {
        long[] values = samples.stream().mapToLong(sample -> sample[column]).filter(value -> value >= 0L).toArray();
        if (values.length == 0) {
            return "none";
        }
        double mean = Arrays.stream(values).average().orElse(0.0D) / 1000.0D;
        double worst = Arrays.stream(values).max().orElse(0L) / 1000.0D;
        return String.format(Locale.ROOT, "%.1f/%.1fus(%d)", mean, worst, values.length);
    }
}
