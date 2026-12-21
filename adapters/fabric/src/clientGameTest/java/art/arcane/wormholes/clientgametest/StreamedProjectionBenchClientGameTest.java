package art.arcane.wormholes.clientgametest;

import art.arcane.optics.render.counters.FractionStat;
import art.arcane.optics.render.counters.FramePhase;
import art.arcane.optics.render.counters.FrameSnapshot;
import art.arcane.optics.render.counters.FrameWindow;
import art.arcane.optics.render.counters.GpuSpan;
import art.arcane.optics.render.counters.GpuTiming;
import art.arcane.optics.render.ViewStyle;
import art.arcane.optics.render.counters.WindowStat;
import art.arcane.wormholes.modded.MinecraftDyedItems;
import art.arcane.wormholes.modded.MinecraftPortal;
import art.arcane.wormholes.modded.WormholesModRuntime;
import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.client.render.ClientPortalRenderer;
import art.arcane.wormholes.modded.client.render.stencil.PortalStencilRenderer;
import art.arcane.wormholes.portal.AmbientParticleStyle;
import art.arcane.wormholes.portal.PortalType;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.ToLongFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static art.arcane.wormholes.clientgametest.NativeClientViewAssertions.runtime;

/**
 * Streamed projection cost as the number of projections grows: N portal pairs whose source apertures form one wall
 * facing the camera, each showing a different destination (coloured concrete wall, wool pillar, stained glass, a water
 * tank). For every N it waits until all views draw and their meshes stop changing, then keeps the counters of a window
 * of frames with phase timing on, again with only the renderer's entry points timed and again with the camera moving, once
 * per streamed view path, then captures the scene with each path and compares the frames pixel by pixel, and writes the captures and
 * {@code streamed-bench/bench.json} into the run directory. Any pixel another path draws differently from the
 * per-projection path fails the run. Counts come from {@code wormholes.streamedBench.counts}
 * (default 1,4,16,64), the window from {@code wormholes.streamedBench.frames}, taken {@code wormholes.streamedBench.rounds}
 * times per path with the paths alternating, so load that drifts during the run falls on both. With
 * {@code wormholes.streamedBench.sky=none} the destinations sit in the nether, whose dimension draws no sky, walled in stone
 * so no lava reaches them. With {@code wormholes.streamedBench.styles=true} each N also times every path with the source
 * portals styled. Views stay streamed because seamless
 * travel is off, so no armed world views exist. Run by name: gametest.py StreamedProjectionBench.
 */
public final class StreamedProjectionBenchClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("WormholesClientGameTest");
    private static final String LINE = "[streamed-bench]";
    private static final int EDGE = 3;
    private static final int SPACING = EDGE + 1;
    static final int SOURCE_Y = 100;
    static final int SOURCE_Z = 40;
    private static final int DESTINATION_X = 4096;
    private static final int DESTINATION_Z = 4096;
    private static final int DESTINATION_STRIDE = 64;
    private static final int DESTINATION_COLUMNS = 8;
    private static final int BIOME_REACH = 40;
    private static final int BIOME_SLICE = 4;
    static final int FOV = 70;
    static final double EYE_HEIGHT = 1.62D;
    private static final double FRAME_MARGIN_BLOCKS = 3.0D;
    private static final int STABLE_TICKS = 60;
    static final int TIMEOUT_TICKS = 1200;
    private static final int CLOCK_READS = 100_000;
    private static final int RECORD_TICKS_PER_FRAME = 40;
    private static final Pattern RENDER_LINE = Pattern.compile("gpu=(\\d+)/(\\d+) mesh=(\\d+) pending=(\\d+)");
    private static final Predicate<FrameSnapshot> GPU_MEASURED = frame -> frame.gpuTiming() == GpuTiming.MEASURED;

    @Override
    public void runTest(ClientGameTestContext context) {
        if (!context.computeOnClient(minecraft -> StreamedBenchTap.supported())) {
            throw new AssertionError("streamed projection counters exist on Minecraft 26.4.1 only");
        }
        List<Integer> counts = counts(System.getProperty("wormholes.streamedBench.counts", "1,4,16,64"));
        int frames = Integer.getInteger("wormholes.streamedBench.frames", 120);
        int rounds = Integer.getInteger("wormholes.streamedBench.rounds", 3);
        int settleTimeout = Integer.getInteger("wormholes.streamedBench.settleTicks", 6000);
        boolean sky = !"none".equals(System.getProperty("wormholes.streamedBench.sky", "on"));
        boolean styled = Boolean.getBoolean("wormholes.streamedBench.styles");
        List<String> order = paths(System.getProperty("wormholes.streamedBench.paths", String.join(",", StreamedPathComparison.PATHS)));
        int largest = counts.stream().mapToInt(Integer::intValue).max().orElseThrow();
        double distance = cameraDistance(largest);
        Vec3 eye = new Vec3(0.5D, SOURCE_Y + gridHeight(largest) / 2.0D, SOURCE_Z + 0.5D + distance);
        ClientViewTestConfig.enableSeamless(false);
        try (TestSingleplayerContext singleplayer = context.worldBuilder().create()) {
            FabricConnection connection = FabricConnection.of(singleplayer);
            connection.waitForChunksDownload();
            context.waitFor(minecraft -> WormholesClient.instance() != null && WormholesClient.instance().session().active(), TIMEOUT_TICKS);
            TestServerContext server = singleplayer.getServer();
            ServerPlayer player = server.computeOnServer(minecraftServer -> connection.getServerPlayer());
            server.runOnServer(minecraftServer -> world(minecraftServer, largest, sky));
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
            Path output = context.computeOnClient(minecraft -> minecraft.gameDirectory.toPath().resolve("streamed-bench"));
            JsonObject report = new JsonObject();
            report.addProperty("minecraft", "26.4.1");
            JsonObject device = new JsonObject();
            for (Map.Entry<String, String> entry : context.computeOnClient(minecraft -> StreamedBenchTap.device()).entrySet()) {
                device.addProperty(entry.getKey(), entry.getValue());
            }
            report.add("device", device);
            report.addProperty("frames", frames);
        report.addProperty("rounds", rounds);
            report.addProperty("cameraDistance", distance);
            report.addProperty("fov", FOV);
            report.addProperty("destinationSky", sky);
            boolean metal = context.computeOnClient(minecraft -> MetalBenchTap.installed());
            boolean shaded = context.computeOnClient(minecraft -> MetalBenchTap.shaded());
            report.addProperty("metalShaders", metal);
            report.addProperty("streamedShading", shaded);
            double clockRead = context.computeOnClient(minecraft -> clockReadCost());
            report.addProperty("clockReadCpuNanos", clockRead);
            JsonArray runs = new JsonArray();
            report.add("runs", runs);
            List<String> failures = new ArrayList<>();
            int settledLargest = 0;
            for (int count : counts) {
                List<UUID> portals = server.computeOnServer(minecraftServer -> build(minecraftServer, player, count, largest, sky));
                JsonObject run = new JsonObject();
                run.addProperty("n", count);
                runs.add(run);
                Settle settle = settle(context, count, settleTimeout);
                run.addProperty("settled", settle.settled());
                run.addProperty("settleTicks", settle.ticks());
                run.addProperty("drawnViews", settle.drawn());
                run.addProperty("meshSections", settle.meshes());
                run.addProperty("pendingBuilds", settle.pending());
                run.addProperty("renderLine", settle.line());
                LOGGER.info("{} n={} settled={} ticks={} drawn={} meshes={} pending={} line={}", LINE, count, settle.settled(), settle.ticks(),
                    settle.drawn(), settle.meshes(), settle.pending(), settle.line());
                if (settle.settled()) {
                    settledLargest = Math.max(settledLargest, count);
                    Map<String, FrameWindow> timed = new LinkedHashMap<>();
                    Map<String, JsonArray> timedFrames = new LinkedHashMap<>();
                    Map<String, JsonArray> outerFrames = new LinkedHashMap<>();
                    Map<String, JsonArray> movingFrames = new LinkedHashMap<>();
                    Map<String, FrameWindow> outer = new LinkedHashMap<>();
                    Map<String, FrameWindow> moving = new LinkedHashMap<>();
                    for (String path : order) {
                        timed.put(path, new FrameWindow(frames * rounds));
                        outer.put(path, new FrameWindow(frames * rounds));
                        moving.put(path, new FrameWindow(frames * rounds));
                        timedFrames.put(path, new JsonArray());
                        outerFrames.put(path, new JsonArray());
                        movingFrames.put(path, new JsonArray());
                    }
                    for (int round = 0; round < rounds; round++) {
                        for (int step = 0; step < order.size(); step++) {
                            String path = order.get(round % 2 == 0 ? step : order.size() - 1 - step);
                            StreamedPathComparison.select(context, path);
                            timedFrames.get(path).add(record(context, timed.get(path), frames, true, count));
                            outerFrames.get(path).add(record(context, outer.get(path), frames, false, count));
                            context.runOnClient(minecraft -> StreamedBenchTap.move(true));
                            movingFrames.get(path).add(record(context, moving.get(path), frames, true, count));
                            context.runOnClient(minecraft -> StreamedBenchTap.move(false));
                        }
                    }
                    JsonObject paths = new JsonObject();
                    for (String path : order) {
                        JsonObject measured = new JsonObject();
                        measured.add("counters", counters(timed.get(path)));
                        measured.add("entryPointsOnly", counters(outer.get(path)));
                        measured.add("moving", counters(moving.get(path)));
                        measured.add("frames", timedFrames.get(path));
                        measured.add("entryPointsOnlyFrames", outerFrames.get(path));
                        measured.add("movingFrames", movingFrames.get(path));
                        paths.add(path, measured);
                        LOGGER.info("{} n={} path={} frames={} moving={}", LINE, count, path, timedFrames.get(path), movingFrames.get(path));
                        check(count, path, timed.get(path), failures);
                    }
                    run.add("paths", paths);
                    if (order.equals(StreamedPathComparison.PATHS)) {
                        JsonObject comparison = StreamedPathComparison.compare(context, output, "n" + count);
                        run.add("comparison", comparison);
                        LOGGER.info("{} n={} comparison={}", LINE, count, comparison);
                        if (StreamedPathComparison.differingPixels(comparison, "tableVsPerProjection") > 0L) {
                            failures.add("n=" + count + " table path differs from per-projection path: " + comparison);
                        }
                        if (StreamedPathComparison.beyondMergedTolerance(comparison, "mergedVsPerProjection")) {
                            failures.add("n=" + count + " merged path differs from per-projection path beyond its tolerance: " + comparison);
                        }
                    }
                    if (styled) {
                        run.add("styles", styles(context, server, player, portals, order, frames));
                    }
                    write(output, report);
                } else {
                    failures.add("n=" + count + " did not settle in " + settleTimeout + " ticks: " + settle.line());
                    write(output, report);
                    server.runOnServer(minecraftServer -> remove(minecraftServer, player, portals));
                    break;
                }
                server.runOnServer(minecraftServer -> remove(minecraftServer, player, portals));
                context.waitFor(minecraft -> ClientPortalRenderer.instance().drawnViews() == 0, TIMEOUT_TICKS);
            }
            report.addProperty("largestSettled", settledLargest);
            write(output, report);
            LOGGER.info("{} report={} largestSettled={}", LINE, output.resolve("bench.json").toAbsolutePath(), settledLargest);
            if (!failures.isEmpty()) {
                throw new AssertionError(String.join("; ", failures));
            }
        }
    }

    /**
     * Times every source portal under each bench style, per path: unstyled, a style capturing every frame, a quarter of frames,
     * a quarter of frames into a 64 by 64 grid, and a held capture. Leaves the portals unstyled.
     */
    private static JsonObject styles(ClientGameTestContext context, TestServerContext server, ServerPlayer player, List<UUID> portals,
                                     List<String> order, int frames) {
        Map<String, ViewStyle> variants = new LinkedHashMap<>();
        variants.put("unstyled", ViewStyle.NONE);
        variants.put("live", ViewStyle.NONE.withMaxHz(ViewStyle.MAX_HZ));
        variants.put("quarter", ViewStyle.NONE.withFrameRatio(0.25F));
        variants.put("quarterGrid64", ViewStyle.NONE.withFrameRatio(0.25F).withGrid(64, 64));
        variants.put("held", ViewStyle.NONE.withHold(true));
        JsonObject styles = new JsonObject();
        for (Map.Entry<String, ViewStyle> variant : variants.entrySet()) {
            restyle(context, server, player, portals, variant.getValue());
            JsonObject paths = new JsonObject();
            for (String path : order) {
                StreamedPathComparison.select(context, path);
                FrameWindow window = new FrameWindow(frames);
                record(context, window, frames, true, portals.size() / 2);
                paths.add(path, counters(window));
            }
            styles.add(variant.getKey(), paths);
            LOGGER.info("{} style={} paths={}", LINE, variant.getKey(), paths);
        }
        restyle(context, server, player, portals, ViewStyle.NONE);
        return styles;
    }

    /** Styles every source portal, the even entries of {@code portals}, and waits until the client has each style. */
    private static void restyle(ClientGameTestContext context, TestServerContext server, ServerPlayer player, List<UUID> portals, ViewStyle style) {
        server.runOnServer(minecraftServer -> {
            for (int index = 0; index < portals.size(); index += 2) {
                if (!runtime(minecraftServer).portals().update(player, portals.get(index), portal -> portal.setStyle(style))) {
                    throw new AssertionError("bench style update refused");
                }
            }
        });
        int sources = portals.size() / 2;
        context.waitFor(minecraft -> WormholesClient.instance().session().portals().values().stream()
            .filter(portal -> portal.style().equals(style)).count() >= sources, TIMEOUT_TICKS);
        context.waitTicks(STABLE_TICKS);
    }

    /** Render-thread CPU time of one thread CPU clock read, the cost of each phase boundary the counters time. */
    private static double clockReadCost() {
        ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        long sink = 0L;
        long started = threads.getCurrentThreadCpuTime();
        for (int read = 0; read < CLOCK_READS; read++) {
            sink += threads.getCurrentThreadCpuTime();
        }
        long spent = threads.getCurrentThreadCpuTime() - started;
        return sink == 0L ? 0.0D : spent / (double) (CLOCK_READS + 1);
    }

    /** Waits until every view draws, no mesh build is pending and the mesh count has held for a while. */
    static Settle settle(ClientGameTestContext context, int count, int timeoutTicks) {
        long stableSince = -1L;
        int lastMeshes = -1;
        for (int tick = 0; tick < timeoutTicks; tick++) {
            Settle state = context.computeOnClient(minecraft -> state(count));
            if (state.drawn() >= count && state.pending() == 0 && state.meshes() == lastMeshes && state.meshes() > 0) {
                if (stableSince < 0L) {
                    stableSince = tick;
                }
                if (tick - stableSince >= STABLE_TICKS) {
                    return new Settle(true, tick, state.drawn(), state.meshes(), state.pending(), state.line());
                }
            } else {
                stableSince = -1L;
            }
            lastMeshes = state.meshes();
            context.waitTick();
        }
        Settle last = context.computeOnClient(minecraft -> state(count));
        return new Settle(false, timeoutTicks, last.drawn(), last.meshes(), last.pending(), last.line());
    }

    private static Settle state(int count) {
        String line = ClientPortalRenderer.instance().debugLine();
        Matcher matcher = RENDER_LINE.matcher(line);
        boolean found = matcher.find();
        int meshes = found ? Integer.parseInt(matcher.group(3)) : -1;
        int pending = found ? Integer.parseInt(matcher.group(4)) : -1;
        int drawn = ClientPortalRenderer.instance().drawnViews() + PortalStencilRenderer.instance().drawnViews();
        return new Settle(false, 0, drawn, meshes, pending, line);
    }

    /**
     * Adds {@code frames} finished frames to {@code window} and returns what the same frames cost beyond the window's
     * counters: the render thread's whole-frame CPU time, the portal phases' CPU time, passes, draws and pipeline binds as
     * mean and worst, how many frames drew all {@code views} views, and under Metal Shaders the variant compiles it ran
     * (and how many failed), the pipelines it gave up on, and its presenting command buffers and their GPU time.
     */
    static JsonObject record(ClientGameTestContext context, FrameWindow window, int frames, boolean phases, int views) {
        MetalBenchTap.Mark before = context.computeOnClient(minecraft -> {
            MetalBenchTap.record(true);
            return MetalBenchTap.mark();
        });
        context.runOnClient(minecraft -> StreamedBenchTap.start(window, frames, phases));
        context.waitFor(minecraft -> StreamedBenchTap.recorded(), Math.max(TIMEOUT_TICKS, frames * RECORD_TICKS_PER_FRAME));
        return context.computeOnClient(minecraft -> {
            StreamedBenchTap.stop();
            MetalBenchTap.record(false);
            MetalBenchTap.Mark after = MetalBenchTap.mark();
            List<FrameSnapshot> recorded = MetalBenchTap.frames();
            JsonObject json = MetalBenchTap.window(before, after, recorded.size());
            json.add("wholeFrameCpuNanos", summary(MetalBenchTap.frameCpu()));
            json.add("projectionTickCpuNanos", summary(MetalBenchTap.projectionTicks()));
            json.add("viewTickCpuNanos", summary(MetalBenchTap.viewTicks()));
            json.add("portalCpuNanos", summary(recorded.stream().map(FrameSnapshot::cpuTotalNanos).toList()));
            json.add("passes", summary(recorded.stream().map(FrameSnapshot::passes).toList()));
            json.add("draws", summary(recorded.stream().map(FrameSnapshot::draws).toList()));
            json.add("pipelineBinds", summary(recorded.stream().map(FrameSnapshot::pipelineBinds).toList()));
            json.add("pipelineNanos", summary(recorded.stream().map(FrameSnapshot::pipelineNanos).toList()));
            json.add("sortCpuNanos", summary(recorded.stream().map(frame -> frame.cpuNanos(FramePhase.TRANSLUCENT_SORT)).toList()));
            json.add("residencyCpuNanos", summary(recorded.stream().map(frame -> frame.cpuNanos(FramePhase.RESIDENCY)).toList()));
            json.addProperty("framesWithAllViews", recorded.stream().filter(frame -> frame.projections() >= views).count());
            return json;
        });
    }

    /** Count, mean, median and worst of a list of per-frame values. */
    private static JsonObject summary(List<Long> values) {
        JsonObject json = new JsonObject();
        List<Long> sorted = new ArrayList<>(values);
        sorted.sort(Long::compare);
        long total = 0L;
        for (long value : sorted) {
            total += value;
        }
        json.addProperty("count", sorted.size());
        json.addProperty("mean", sorted.isEmpty() ? 0.0D : total / (double) sorted.size());
        json.addProperty("median", sorted.isEmpty() ? 0L : sorted.get(sorted.size() / 2));
        json.addProperty("max", sorted.isEmpty() ? 0L : sorted.get(sorted.size() - 1));
        return json;
    }

    private static void check(int count, String path, FrameWindow window, List<String> failures) {
        long projections = window.stat(FrameSnapshot::projections).min();
        if (projections < count) {
            failures.add("n=" + count + " " + path + " drew as few as " + projections + " projections in a frame");
        }
        long passes = window.stat(FrameSnapshot::passes).min();
        if (!path.equals(StreamedPathComparison.MERGED) && passes < projections) {
            failures.add("n=" + count + " opened " + passes + " passes for " + projections + " projections");
        }
        if (window.stat(FrameSnapshot::draws).min() == 0L || window.stat(FrameSnapshot::sections).min() == 0L
            || window.stat(FrameSnapshot::cpuTotalNanos).min() == 0L) {
            failures.add("n=" + count + " has frames with no draws, sections or CPU time");
        }
        boolean gpuOffered = window.count(frame -> frame.gpuTiming() != GpuTiming.UNAVAILABLE) > 0;
        if (gpuOffered && (window.count(GPU_MEASURED) == 0 || window.stat(FrameSnapshot::gpuTotalNanos, GPU_MEASURED).median() == 0L)) {
            failures.add("n=" + count + " recorded GPU timestamps but measured no GPU time");
        }
    }

    private static JsonObject counters(FrameWindow window) {
        JsonObject counters = new JsonObject();
        counters.addProperty("frames", window.size());
        counters.add("passes", stat(window.stat(FrameSnapshot::passes)));
        counters.add("skyPasses", stat(window.stat(FrameSnapshot::skyPasses)));
        counters.add("featurePasses", stat(window.stat(FrameSnapshot::featurePasses)));
        counters.add("draws", stat(window.stat(FrameSnapshot::draws)));
        counters.add("elements", stat(window.stat(FrameSnapshot::elements)));
        counters.add("instances", stat(window.stat(FrameSnapshot::instances)));
        counters.add("projections", stat(window.stat(FrameSnapshot::projections)));
        counters.add("captures", stat(window.stat(FrameSnapshot::captures)));
        counters.add("surfaceDraws", stat(window.stat(FrameSnapshot::surfaceDraws)));
        counters.addProperty("capturesMean", mean(window, FrameSnapshot::captures));
        int depths = (int) window.stat(FrameSnapshot::depths).max();
        JsonArray byDepth = new JsonArray();
        for (int depth = 0; depth < depths; depth++) {
            int level = depth;
            byDepth.add(stat(window.stat(frame -> frame.projections(level))));
        }
        counters.add("projectionsByDepth", byDepth);
        JsonArray coverageByDepth = new JsonArray();
        for (int depth = 0; depth < depths; depth++) {
            int level = depth;
            coverageByDepth.add(stat(window.fractionStat(frame -> frame.coverage(level))));
        }
        counters.add("coverageByDepth", coverageByDepth);
        counters.add("sections", stat(window.stat(FrameSnapshot::sections)));
        counters.add("uploads", stat(window.stat(FrameSnapshot::uploads)));
        counters.add("uploadBytes", stat(window.stat(FrameSnapshot::uploadBytes)));
        counters.add("pipelineBinds", stat(window.stat(FrameSnapshot::pipelineBinds)));
        counters.add("pipelineNanos", stat(window.stat(FrameSnapshot::pipelineNanos)));
        counters.add("clockReads", stat(window.stat(FrameSnapshot::clockReads)));
        counters.add("cpuTotalNanos", stat(window.stat(FrameSnapshot::cpuTotalNanos)));
        JsonObject cpu = new JsonObject();
        for (FramePhase phase : FramePhase.values()) {
            cpu.add(phase.name(), stat(window.stat(frame -> frame.cpuNanos(phase))));
        }
        counters.add("cpuNanos", cpu);
        int measured = window.count(GPU_MEASURED);
        counters.addProperty("gpuMeasuredFrames", measured);
        counters.addProperty("gpuUnavailableFrames", window.count(frame -> frame.gpuTiming() == GpuTiming.UNAVAILABLE));
        if (measured > 0) {
            counters.add("gpuTotalNanos", stat(window.stat(FrameSnapshot::gpuTotalNanos, GPU_MEASURED)));
            JsonObject gpu = new JsonObject();
            for (GpuSpan span : GpuSpan.values()) {
                gpu.add(span.name(), stat(window.stat(frame -> frame.gpuNanos(span), GPU_MEASURED)));
            }
            counters.add("gpuNanos", gpu);
        } else {
            counters.addProperty("gpuTotalNanos", "unavailable");
        }
        return counters;
    }

    /** The counter's mean over the window, summed from how many frames reach each value. */
    private static double mean(FrameWindow window, ToLongFunction<FrameSnapshot> counter) {
        long highest = window.stat(counter).max();
        long total = 0L;
        for (long value = 1L; value <= highest; value++) {
            long reached = value;
            total += window.count(frame -> counter.applyAsLong(frame) >= reached);
        }
        return total / (double) window.size();
    }

    private static JsonObject stat(FractionStat stat) {
        JsonObject json = new JsonObject();
        json.addProperty("min", stat.min());
        json.addProperty("median", stat.median());
        json.addProperty("max", stat.max());
        return json;
    }

    private static JsonObject stat(WindowStat stat) {
        JsonObject json = new JsonObject();
        json.addProperty("min", stat.min());
        json.addProperty("median", stat.median());
        json.addProperty("max", stat.max());
        return json;
    }

    private static void write(Path output, JsonObject report) {
        Gson gson = new GsonBuilder().setPrettyPrinting().create();
        try {
            Files.createDirectories(output);
            Files.writeString(output.resolve("bench.json"), gson.toJson(report) + "\n");
        } catch (IOException failure) {
            throw new UncheckedIOException("streamed bench report could not be written to " + output, failure);
        }
    }

    static void world(MinecraftServer server, int largest, boolean sky) {
        ServerLevel level = server.overworld();
        ServerLevel destinations = destinationLevel(server, sky);
        level.getGameRules().set(GameRules.ADVANCE_TIME, false, server);
        level.getGameRules().set(GameRules.ADVANCE_WEATHER, false, server);
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set noon");
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "weather clear");
        for (int index = 0; index < largest; index++) {
            destinationScene(destinations, destination(index), index, sky);
        }
    }

    /**
     * Looking from the destination portal along -z: stone floor, a concrete back wall, a wool pillar, a water tank
     * walled in glass and a stained glass bar in front. Colours follow the index, so no two destinations look alike.
     */
    private static void destinationScene(ServerLevel level, BlockPos min, int index, boolean sky) {
        int center = min.getX() + 1;
        int y = min.getY();
        int z = min.getZ();
        DyeColor wall = DyeColor.byId(index % 16);
        DyeColor pillar = DyeColor.byId((index / 16 * 4 + 8) % 16);
        DyeColor pane = DyeColor.byId((index * 7 + 5) % 16);
        if (!sky) {
            uniformBiome(level, center - BIOME_REACH, y - BIOME_REACH, z - 20, center + BIOME_REACH, y + BIOME_REACH, z + BIOME_REACH);
            fill(level, center - 7, y - 3, z - 12, center + 7, y + 11, z + 4, Blocks.STONE.defaultBlockState());
        }
        fill(level, center - 5, y - 1, z - 10, center + 5, y + 9, z + 2, Blocks.AIR.defaultBlockState());
        fill(level, center - 5, y - 1, z - 9, center + 5, y - 1, z - 1, Blocks.STONE.defaultBlockState());
        fill(level, center - 5, y, z - 9, center + 5, y + 8, z - 9, MinecraftDyedItems.concreteBlock(wall).defaultBlockState());
        fill(level, center - 2, y, z - 6, center - 2, y + 2, z - 6, MinecraftDyedItems.woolBlock(pillar).defaultBlockState());
        fill(level, center, y, z - 4, center + 2, y, z - 4, Blocks.GLASS.defaultBlockState());
        fill(level, center + 1, y, z - 5, center + 1, y, z - 3, Blocks.GLASS.defaultBlockState());
        level.setBlockAndUpdate(new BlockPos(center + 1, y, z - 4), Blocks.WATER.defaultBlockState());
        fill(level, center - 1, y + 2, z - 2, center + 1, y + 2, z - 2, MinecraftDyedItems.glassBlock(pane).defaultBlockState());
    }

    static List<UUID> build(MinecraftServer server, ServerPlayer player, int count, int largest, boolean sky) {
        WormholesModRuntime runtime = runtime(server);
        ServerLevel level = server.overworld();
        ServerLevel destinations = destinationLevel(server, sky);
        int columns = columns(count);
        int width = columns * SPACING - 1;
        int height = gridHeight(count);
        int left = -(width / 2);
        int bottom = SOURCE_Y + (gridHeight(largest) - height) / 2;
        List<UUID> created = new ArrayList<>(count * 2);
        for (int index = 0; index < count; index++) {
            BlockPos sourceMin = new BlockPos(left + index % columns * SPACING, bottom + index / columns * SPACING, SOURCE_Z);
            MinecraftPortal source = runtime.portals().create(player.getUUID(), level, NativeClientViewAssertions.cells(sourceMin), PortalType.PORTAL,
                new Vec3(0, 0, -1));
            MinecraftPortal destination = runtime.portals().create(player.getUUID(), destinations, NativeClientViewAssertions.cells(destination(index)),
                PortalType.PORTAL, new Vec3(0, 0, -1));
            if (source == null || destination == null) {
                throw new AssertionError("bench portal " + index + " creation rejected");
            }
            created.add(source.getId());
            created.add(destination.getId());
            source.setAmbientStyle(AmbientParticleStyle.OFF);
            destination.setAmbientStyle(AmbientParticleStyle.OFF);
            if (!runtime.portals().link(player, source.getId(), destination.getId())) {
                throw new AssertionError("bench portal " + index + " link rejected");
            }
        }
        return created;
    }

    static void remove(MinecraftServer server, ServerPlayer player, List<UUID> portals) {
        WormholesModRuntime runtime = runtime(server);
        for (UUID id : portals) {
            runtime.portals().remove(player, id);
        }
    }

    private static ServerLevel destinationLevel(MinecraftServer server, boolean sky) {
        return sky ? server.overworld() : Objects.requireNonNull(server.getLevel(Level.NETHER));
    }

    static BlockPos destination(int index) {
        return new BlockPos(DESTINATION_X + index % DESTINATION_COLUMNS * DESTINATION_STRIDE, SOURCE_Y,
            DESTINATION_Z + index / DESTINATION_COLUMNS * DESTINATION_STRIDE);
    }

    private static int columns(int count) {
        return (int) Math.ceil(Math.sqrt(count));
    }

    static int gridHeight(int count) {
        int columns = columns(count);
        int rows = (count + columns - 1) / columns;
        return rows * SPACING - 1;
    }

    /** The distance at which the largest grid fits the vertical field of view with a margin. */
    static double cameraDistance(int largest) {
        double halfHeight = gridHeight(largest) / 2.0D + FRAME_MARGIN_BLOCKS;
        return Math.ceil(halfHeight / Math.tan(Math.toRadians(FOV / 2.0D)));
    }

    private static List<String> paths(String property) {
        List<String> paths = new ArrayList<>();
        for (String part : property.split(",")) {
            String path = part.trim();
            if (!StreamedPathComparison.PATHS.contains(path)) {
                throw new IllegalArgumentException("bench path " + path);
            }
            paths.add(path);
        }
        return List.copyOf(paths);
    }

    private static List<Integer> counts(String property) {
        List<Integer> counts = new ArrayList<>();
        for (String part : property.split(",")) {
            int count = Integer.parseInt(part.trim());
            if (count < 1) {
                throw new IllegalArgumentException("bench count " + count);
            }
            counts.add(count);
        }
        return List.copyOf(counts);
    }

    /**
     * Nether biomes differ in fog colour and the camera's fog follows the biomes it passes through over time, so two
     * captures of the same frame can disagree. One biome around every destination and its cameras keeps the fog fixed.
     */
    private static void uniformBiome(ServerLevel level, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        for (int chunkX = minX >> 4; chunkX <= maxX >> 4; chunkX++) {
            for (int chunkZ = minZ >> 4; chunkZ <= maxZ >> 4; chunkZ++) {
                level.getChunk(chunkX, chunkZ);
            }
        }
        for (int sliceZ = minZ; sliceZ <= maxZ; sliceZ += BIOME_SLICE) {
            String command = "execute in minecraft:the_nether run fillbiome " + minX + " " + minY + " " + sliceZ + " " + maxX + " " + maxY + " "
                + Math.min(maxZ, sliceZ + BIOME_SLICE - 1) + " minecraft:nether_wastes";
            level.getServer().getCommands().performPrefixedCommand(level.getServer().createCommandSourceStack(), command);
        }
        BlockPos probe = new BlockPos((minX + maxX) / 2, (minY + maxY) / 2, maxZ);
        if (!level.getBiome(probe).is(Biomes.NETHER_WASTES)) {
            throw new AssertionError("bench destination biome not set at " + probe);
        }
    }

    private static void fill(ServerLevel level, int minX, int minY, int minZ, int maxX, int maxY, int maxZ, BlockState state) {
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    level.setBlockAndUpdate(cursor.set(x, y, z), state);
                }
            }
        }
    }

    record Settle(boolean settled, int ticks, int drawn, int meshes, int pending, String line) {
    }
}
