package art.arcane.wormholes.clientgametest;

import art.arcane.optics.plate.ViewPlateCache;
import art.arcane.wormholes.modded.WormholesModRuntime;
import art.arcane.wormholes.modded.client.WormholesClient;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static art.arcane.wormholes.clientgametest.NativeClientViewAssertions.runtime;

/**
 * Server cost of stationary streamed views. One observer stands still in front of N portal pairs (the streamed bench
 * layout); after the client's views settle and the server's plate builds stop, the server's plate counters and CPU are
 * sampled once a second for a window (1600 ticks by default). Scene {@code idle} changes nothing, so plate builds must stop and the capture
 * queue must stay empty. Scene {@code hot} puts a lit campfire, a contained lava pool and fire on netherrack in front of every
 * destination portal and toggles one glowstone block per portal every {@link #TOGGLE_TICKS} ticks, so builds must
 * follow those changes only. A window with no portals gives the server's idle CPU per tick. Counts come from
 * {@code wormholes.plateSteady.counts} (default 1,4,16), scenes from {@code wormholes.plateSteady.scenes}, the window
 * length from {@code wormholes.plateSteady.windowTicks}. Writes {@code plate-steady/report.json} in the run directory.
 */
public final class PlateSteadyStateClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("WormholesClientGameTest");
    private static final String LINE = "[plate-steady]";
    static final int TOGGLE_TICKS = 40;
    private static final int SAMPLE_TICKS = 20;
    private static final int FILLED_SAMPLES = 5;

    @Override
    public void runTest(ClientGameTestContext context) {
        List<Integer> counts = ints(System.getProperty("wormholes.plateSteady.counts", "1,4,16"));
        List<String> scenes = List.of(System.getProperty("wormholes.plateSteady.scenes", "idle,hot").split(","));
        int windowTicks = Integer.getInteger("wormholes.plateSteady.windowTicks", 1600);
        int settleTimeout = Integer.getInteger("wormholes.plateSteady.settleTicks", 6000);
        boolean enforce = !"false".equals(System.getProperty("wormholes.plateSteady.assert", "true"));
        int largest = counts.stream().mapToInt(Integer::intValue).max().orElseThrow();
        double distance = StreamedProjectionBenchClientGameTest.cameraDistance(largest);
        Vec3 eye = new Vec3(0.5D, StreamedProjectionBenchClientGameTest.SOURCE_Y + StreamedProjectionBenchClientGameTest.gridHeight(largest) / 2.0D,
            StreamedProjectionBenchClientGameTest.SOURCE_Z + 0.5D + distance);
        ClientViewTestConfig.enableSeamless(false);
        List<String> failures = new ArrayList<>();
        JsonObject report = new JsonObject();
        JsonArray runs = new JsonArray();
        report.add("runs", runs);
        try (TestSingleplayerContext singleplayer = context.worldBuilder().create()) {
            FabricConnection connection = FabricConnection.of(singleplayer);
            connection.waitForChunksDownload();
            context.waitFor(minecraft -> WormholesClient.instance() != null && WormholesClient.instance().session().active(),
                StreamedProjectionBenchClientGameTest.TIMEOUT_TICKS);
            TestServerContext server = singleplayer.getServer();
            ServerPlayer player = server.computeOnServer(minecraftServer -> connection.getServerPlayer());
            long serverThread = server.computeOnServer(minecraftServer -> Thread.currentThread().threadId());
            server.runOnServer(minecraftServer -> StreamedProjectionBenchClientGameTest.world(minecraftServer, largest, true));
            server.runOnServer(minecraftServer -> {
                player.setGameMode(GameType.CREATIVE);
                player.getAbilities().mayfly = true;
                player.getAbilities().flying = true;
                player.onUpdateAbilities();
                player.teleportTo(minecraftServer.overworld(), eye.x, eye.y - StreamedProjectionBenchClientGameTest.EYE_HEIGHT, eye.z, Set.of(),
                    180.0F, 0.0F, false);
                player.setDeltaMovement(Vec3.ZERO);
            });
            context.waitFor(minecraft -> minecraft.player.position().distanceTo(
                new Vec3(eye.x, eye.y - StreamedProjectionBenchClientGameTest.EYE_HEIGHT, eye.z)) < 0.05D, StreamedProjectionBenchClientGameTest.TIMEOUT_TICKS);
            context.getInput().lookAt(180.0F, 0.0F);
            connection.waitForChunksRender();
            Window baseline = window(context, server, serverThread, 0, "none", windowTicks, List.of());
            runs.add(baseline.json());
            for (int count : counts) {
                for (String scene : scenes) {
                    List<UUID> portals = server.computeOnServer(minecraftServer ->
                        StreamedProjectionBenchClientGameTest.build(minecraftServer, player, count, largest, true));
                    List<BlockPos> toggles = server.computeOnServer(minecraftServer -> "hot".equals(scene) ? hot(minecraftServer, count) : List.of());
                    StreamedProjectionBenchClientGameTest.Settle settle = StreamedProjectionBenchClientGameTest.settle(context, count, settleTimeout);
                    if (!settle.settled()) {
                        failures.add("n=" + count + " scene=" + scene + " did not settle: " + settle.line());
                    }
                    int filled = filled(context, server, serverThread, settleTimeout);
                    if (filled < 0) {
                        failures.add("n=" + count + " scene=" + scene + " server plates kept building through the settle timeout");
                    }
                    Window measured = window(context, server, serverThread, count, scene, windowTicks, toggles);
                    JsonObject json = measured.json();
                    json.addProperty("settleTicks", settle.ticks());
                    json.addProperty("serverFillTicks", filled);
                    json.addProperty("clientMeshes", settle.meshes());
                    json.addProperty("serverCpuNanosPerTickPerPortalAboveIdle",
                        (measured.serverCpuNanosPerTick() - baseline.serverCpuNanosPerTick()) / count);
                    runs.add(json);
                    if (enforce) {
                        check(measured, failures);
                    }
                    server.runOnServer(minecraftServer -> {
                        if ("hot".equals(scene)) {
                            cool(minecraftServer, count);
                        }
                        StreamedProjectionBenchClientGameTest.remove(minecraftServer, player, portals);
                    });
                    context.waitTicks(100);
                }
            }
        }
        Path output = context.computeOnClient(minecraft -> minecraft.gameDirectory.toPath().resolve("plate-steady"));
        write(output, report);
        LOGGER.info("{} report={}", LINE, output.resolve("report.json").toAbsolutePath());
        if (!failures.isEmpty()) {
            throw new AssertionError(String.join("; ", failures));
        }
    }

    /**
     * Stationary views over unchanged content build nothing and queue nothing; over changing content the queue drains
     * once the changes stop (the last {@link #TOGGLE_TICKS} ticks of a window change nothing) and builds stay within
     * the plates those changes can reach: at most 27 sections around each
     * changed block for its light, per toggle, per portal.
     */
    private static void check(Window window, List<String> failures) {
        String label = "n=" + window.count() + " scene=" + window.scene();
        if (window.finalQueue() != 0) {
            failures.add(label + " capture queue did not drain: " + window.finalQueue());
        }
        if ("idle".equals(window.scene()) && window.builds() != 0) {
            failures.add(label + " stationary views over unchanged content built " + window.builds() + " plates");
        }
        if ("hot".equals(window.scene())) {
            long toggles = (long) (window.ticks() - TOGGLE_TICKS) / TOGGLE_TICKS * window.count();
            long bound = toggles * 27L;
            if (window.builds() > bound) {
                failures.add(label + " built " + window.builds() + " plates for " + toggles + " block changes (bound " + bound + ")");
            }
        }
    }

    /**
     * The client settles on what it can draw, which its section history can restore before the server has built the
     * plates behind it; this waits for the server's builds to stop and its capture queue to drain for
     * {@link #FILLED_SAMPLES} samples in a row. Returns the ticks waited, or -1 on timeout.
     */
    private static int filled(ClientGameTestContext context, TestServerContext server, long serverThread, int timeoutTicks) {
        ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        Sample previous = server.computeOnServer(minecraftServer -> sample(minecraftServer, threads, serverThread));
        int quiet = 0;
        for (int tick = SAMPLE_TICKS; tick <= timeoutTicks; tick += SAMPLE_TICKS) {
            context.waitTicks(SAMPLE_TICKS);
            Sample now = server.computeOnServer(minecraftServer -> sample(minecraftServer, threads, serverThread));
            quiet = now.builds() == previous.builds() && now.queue() == 0 ? quiet + 1 : 0;
            previous = now;
            if (quiet >= FILLED_SAMPLES) {
                return tick;
            }
        }
        return -1;
    }

    private static Window window(ClientGameTestContext context, TestServerContext server, long serverThread, int count, String scene, int ticks,
                                 List<BlockPos> toggles) {
        ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        Sample start = server.computeOnServer(minecraftServer -> sample(minecraftServer, threads, serverThread));
        Sample previous = start;
        long maxQueue = start.queue();
        long maxBytes = start.bytes();
        JsonArray seconds = new JsonArray();
        for (int tick = 1; tick <= ticks; tick++) {
            if (!toggles.isEmpty() && tick % TOGGLE_TICKS == 0 && tick <= ticks - TOGGLE_TICKS) {
                boolean on = tick / TOGGLE_TICKS % 2 == 1;
                server.runOnServer(minecraftServer -> {
                    ServerLevel level = minecraftServer.overworld();
                    for (BlockPos position : toggles) {
                        level.setBlockAndUpdate(position, on ? Blocks.GLOWSTONE.defaultBlockState() : Blocks.AIR.defaultBlockState());
                    }
                });
            }
            context.waitTick();
            if (tick % SAMPLE_TICKS == 0) {
                Sample now = server.computeOnServer(minecraftServer -> sample(minecraftServer, threads, serverThread));
                maxQueue = Math.max(maxQueue, now.queue());
                maxBytes = Math.max(maxBytes, now.bytes());
                long builds = now.builds() - previous.builds();
                long serverCpu = now.serverCpu() - previous.serverCpu();
                long workerCpu = now.workerCpu() - previous.workerCpu();
                long serverTicks = Math.max(1L, now.serverTick() - previous.serverTick());
                LOGGER.info("{} n={} scene={} t={} plates={} bytes={} builds={} queue={} serverCpuUsPerTick={} workerCpuUs={}", LINE, count, scene,
                    tick / SAMPLE_TICKS, now.plates(), now.bytes(), builds, now.queue(), serverCpu / serverTicks / 1000L, workerCpu / 1000L);
                JsonObject second = new JsonObject();
                second.addProperty("plates", now.plates());
                second.addProperty("bytes", now.bytes());
                second.addProperty("builds", builds);
                second.addProperty("queue", now.queue());
                second.addProperty("serverCpuNanosPerTick", serverCpu / serverTicks);
                second.addProperty("workerCpuNanos", workerCpu);
                seconds.add(second);
                previous = now;
            }
        }
        Sample end = previous;
        long serverTicks = Math.max(1L, end.serverTick() - start.serverTick());
        Window window = new Window(count, scene, ticks, end.builds() - start.builds(), end.queue(), maxQueue, end.plates(), maxBytes,
            (end.serverCpu() - start.serverCpu()) / (double) serverTicks, (end.workerCpu() - start.workerCpu()) / (double) serverTicks, seconds);
        LOGGER.info("{} n={} scene={} SUMMARY builds={} finalQueue={} maxQueue={} plates={} maxBytes={} serverCpuUsPerTick={} workerCpuUsPerTick={}",
            LINE, count, scene, window.builds(), window.finalQueue(), window.maxQueue(), window.plates(), window.maxBytes(),
            Math.round(window.serverCpuNanosPerTick() / 1000.0D), Math.round(window.workerCpuNanosPerTick() / 1000.0D));
        return window;
    }

    private static Sample sample(MinecraftServer server, ThreadMXBean threads, long serverThread) {
        WormholesModRuntime runtime = runtime(server);
        ViewPlateCache<BlockState, ServerLevel> plates = runtime.projections().plates();
        long workers = 0L;
        for (ThreadInfo info : threads.getThreadInfo(threads.getAllThreadIds())) {
            if (info != null && (info.getThreadName().startsWith("Wormholes-Plate-") || info.getThreadName().startsWith("Wormholes-view-"))) {
                workers += Math.max(0L, threads.getThreadCpuTime(info.getThreadId()));
            }
        }
        return new Sample(server.getTickCount(), plates.size(), plates.bytes(), plates.buildsCompleted(), runtime.projections().plateCaptureQueueSize(),
            threads.getThreadCpuTime(serverThread), workers);
    }

    /** Lit campfire, a walled lava pool and fire on netherrack in front of each destination portal; returns the toggled positions. */
    private static List<BlockPos> hot(MinecraftServer server, int count) {
        ServerLevel level = server.overworld();
        List<BlockPos> toggles = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            BlockPos min = StreamedProjectionBenchClientGameTest.destination(index);
            int center = min.getX() + 1;
            int y = min.getY();
            int z = min.getZ();
            level.setBlockAndUpdate(new BlockPos(center - 3, y, z - 3), Blocks.CAMPFIRE.defaultBlockState().setValue(BlockStateProperties.LIT, true));
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    level.setBlockAndUpdate(new BlockPos(center + 3 + dx, y, z - 6 + dz), Blocks.STONE.defaultBlockState());
                }
            }
            level.setBlockAndUpdate(new BlockPos(center + 3, y, z - 6), Blocks.LAVA.defaultBlockState());
            level.setBlockAndUpdate(new BlockPos(center - 4, y - 1, z - 6), Blocks.NETHERRACK.defaultBlockState());
            level.setBlockAndUpdate(new BlockPos(center - 4, y, z - 6), Blocks.FIRE.defaultBlockState());
            toggles.add(new BlockPos(center + 3, y, z - 2));
        }
        return toggles;
    }

    private static void cool(MinecraftServer server, int count) {
        ServerLevel level = server.overworld();
        for (int index = 0; index < count; index++) {
            BlockPos min = StreamedProjectionBenchClientGameTest.destination(index);
            int center = min.getX() + 1;
            int y = min.getY();
            int z = min.getZ();
            level.setBlockAndUpdate(new BlockPos(center - 3, y, z - 3), Blocks.AIR.defaultBlockState());
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    level.setBlockAndUpdate(new BlockPos(center + 3 + dx, y, z - 6 + dz), Blocks.AIR.defaultBlockState());
                }
            }
            level.setBlockAndUpdate(new BlockPos(center - 4, y, z - 6), Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(new BlockPos(center - 4, y - 1, z - 6), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(new BlockPos(center + 3, y, z - 2), Blocks.AIR.defaultBlockState());
        }
    }

    private static List<Integer> ints(String property) {
        List<Integer> values = new ArrayList<>();
        for (String part : property.split(",")) {
            values.add(Integer.parseInt(part.trim()));
        }
        return List.copyOf(values);
    }

    private static void write(Path output, JsonObject report) {
        Gson gson = new GsonBuilder().setPrettyPrinting().create();
        try {
            Files.createDirectories(output);
            Files.writeString(output.resolve("report.json"), gson.toJson(report) + "\n");
        } catch (IOException failure) {
            throw new UncheckedIOException("plate steady-state report could not be written to " + output, failure);
        }
    }

    private record Sample(int serverTick, int plates, long bytes, long builds, int queue, long serverCpu, long workerCpu) {
    }

    private record Window(int count, String scene, int ticks, long builds, int finalQueue, long maxQueue, int plates, long maxBytes,
                          double serverCpuNanosPerTick, double workerCpuNanosPerTick, JsonArray seconds) {
        JsonObject json() {
            JsonObject json = new JsonObject();
            json.addProperty("n", count);
            json.addProperty("scene", scene);
            json.addProperty("ticks", ticks);
            json.addProperty("builds", builds);
            json.addProperty("finalQueue", finalQueue);
            json.addProperty("maxQueue", maxQueue);
            json.addProperty("plates", plates);
            json.addProperty("maxBytes", maxBytes);
            json.addProperty("serverCpuNanosPerTick", serverCpuNanosPerTick);
            json.addProperty("workerCpuNanosPerTick", workerCpuNanosPerTick);
            json.add("seconds", seconds);
            return json;
        }
    }
}
