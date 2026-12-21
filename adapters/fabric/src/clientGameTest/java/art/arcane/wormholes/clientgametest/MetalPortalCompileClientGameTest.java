package art.arcane.wormholes.clientgametest;

import art.arcane.optics.render.counters.FrameWindow;
import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.client.render.ClientPortalRenderer;
import com.google.gson.JsonObject;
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

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Metal Shaders with N streamed views into overworld destinations (sky visible, shading active): once the views have
 * drawn and warmed up, a window of frames runs no pipeline compile on the render thread, fails none, leaves no Wormholes
 * pipeline in Metal Shaders' failed set, and draws every view on every frame. A pipeline that fails to build under
 * Metal Shaders is built again on every request, so a failing portal sky turns each frame into N compiles. The view count
 * comes from {@code wormholes.metalCompile.views} (default 4), the window from {@code wormholes.metalCompile.frames}
 * (default 120). Needs Minecraft 26.4.1 and the Metal Shaders jar: gametest.py MetalPortalCompile --metal jar.
 */
public final class MetalPortalCompileClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("WormholesClientGameTest");
    private static final String LINE = "[metal-compile]";
    private static final String WORMHOLES_PIPELINE = "wormholes:";
    private static final int WARMUP_FRAMES = 30;
    private static final int SETTLE_TICKS = 6000;

    @Override
    public void runTest(ClientGameTestContext context) {
        if (!context.computeOnClient(minecraft -> StreamedBenchTap.supported() && MetalBenchTap.installed())) {
            throw new AssertionError("needs Minecraft 26.4.1 with Metal Shaders installed");
        }
        int views = Integer.getInteger("wormholes.metalCompile.views", 4);
        int frames = Integer.getInteger("wormholes.metalCompile.frames", 120);
        double distance = StreamedProjectionBenchClientGameTest.cameraDistance(views);
        Vec3 eye = new Vec3(0.5D, StreamedProjectionBenchClientGameTest.SOURCE_Y + StreamedProjectionBenchClientGameTest.gridHeight(views) / 2.0D,
            StreamedProjectionBenchClientGameTest.SOURCE_Z + 0.5D + distance);
        double feet = eye.y - StreamedProjectionBenchClientGameTest.EYE_HEIGHT;
        int timeout = StreamedProjectionBenchClientGameTest.TIMEOUT_TICKS;
        ClientViewTestConfig.enableSeamless(false);
        try (TestSingleplayerContext singleplayer = context.worldBuilder().create()) {
            FabricConnection connection = FabricConnection.of(singleplayer);
            connection.waitForChunksDownload();
            context.waitFor(minecraft -> WormholesClient.instance() != null && WormholesClient.instance().session().active(), timeout);
            TestServerContext server = singleplayer.getServer();
            ServerPlayer player = server.computeOnServer(minecraftServer -> connection.getServerPlayer());
            server.runOnServer(minecraftServer -> StreamedProjectionBenchClientGameTest.world(minecraftServer, views, true));
            context.runOnClient(minecraft -> {
                minecraft.options.setCameraType(CameraType.FIRST_PERSON);
                minecraft.options.bobView().set(false);
                minecraft.options.fov().set(StreamedProjectionBenchClientGameTest.FOV);
                if (!ClientGui.hudHidden(minecraft)) {
                    ClientGui.toggleHud(minecraft);
                }
            });
            server.runOnServer(minecraftServer -> {
                player.setGameMode(GameType.CREATIVE);
                player.getAbilities().mayfly = true;
                player.getAbilities().flying = true;
                player.onUpdateAbilities();
                player.teleportTo(minecraftServer.overworld(), eye.x, feet, eye.z, Set.of(), 180.0F, 0.0F, false);
                player.setDeltaMovement(Vec3.ZERO);
            });
            context.waitFor(minecraft -> minecraft.player.position().distanceTo(new Vec3(eye.x, feet, eye.z)) < 0.05D, timeout);
            context.getInput().lookAt(180.0F, 0.0F);
            connection.waitForChunksRender();
            List<UUID> portals = server.computeOnServer(minecraftServer -> StreamedProjectionBenchClientGameTest.build(minecraftServer, player, views, views, true));
            StreamedProjectionBenchClientGameTest.Settle settle = StreamedProjectionBenchClientGameTest.settle(context, views, SETTLE_TICKS);
            if (!settle.settled()) {
                throw new AssertionError(views + " views did not settle: " + settle.line());
            }
            if (!context.computeOnClient(minecraft -> ClientPortalRenderer.instance().streamedShadingActive())) {
                throw new AssertionError("Metal Shaders is installed but streamed views are not shaded by it");
            }
            StreamedProjectionBenchClientGameTest.record(context, new FrameWindow(WARMUP_FRAMES), WARMUP_FRAMES, false, views);
            JsonObject window = StreamedProjectionBenchClientGameTest.record(context, new FrameWindow(frames), frames, false, views);
            LOGGER.info("{} views={} window={}", LINE, views, window);
            server.runOnServer(minecraftServer -> StreamedProjectionBenchClientGameTest.remove(minecraftServer, player, portals));
            List<String> failures = new ArrayList<>();
            long compiles = window.get("renderThreadCompiles").getAsLong();
            long failed = window.get("renderThreadFailedCompiles").getAsLong();
            if (compiles != 0L) {
                failures.add(compiles + " render-thread pipeline compiles in " + frames + " frames after warmup");
            }
            if (failed != 0L) {
                failures.add(failed + " failed render-thread pipeline compiles");
            }
            for (String name : window.get("failedVariants").getAsString().split(",")) {
                if (name.startsWith(WORMHOLES_PIPELINE)) {
                    failures.add("Metal Shaders failed to build " + name);
                }
            }
            long allViews = window.get("framesWithAllViews").getAsLong();
            if (allViews != window.get("portalFrames").getAsLong()) {
                failures.add("only " + allViews + " of " + window.get("portalFrames").getAsLong() + " frames drew all " + views + " views");
            }
            if (!failures.isEmpty()) {
                throw new AssertionError(String.join("; ", failures));
            }
        }
    }
}
