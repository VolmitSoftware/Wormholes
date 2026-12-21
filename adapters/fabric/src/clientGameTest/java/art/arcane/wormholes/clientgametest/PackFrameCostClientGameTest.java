package art.arcane.wormholes.clientgametest;

import art.arcane.wormholes.modded.client.render.stencil.PortalBackends;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.gamerules.GameRules;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.ToLongFunction;

/**
 * What a shader pack frame per portal view costs: after the game's own pack frame, N extra pack frames run through N
 * per-view Iris pipelines (see {@link PackFrameCostTap}), for each N in {@code wormholes.packFrameCost.counts}
 * (default 0,1,4,12,16), in {@code wormholes.packFrameCost.rounds} rounds. Each window reports render-thread CPU per
 * frame, GPU time per frame from device timestamps, the CPU of the extra frames alone, pipeline compiles and the
 * per-view pipeline cache counters. Needs -Dwormholes.test.packFrameCost=true. Run by name: gametest.py PackFrameCost.
 */
public final class PackFrameCostClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("WormholesClientGameTest");
    private static final String LINE = "[pack-frame-cost]";
    private static final int TIMEOUT_TICKS = 1200;
    private static final int SETTLE_TICKS = 100;
    private static final int NATIVE_WIDTH = 1920;
    private static final int NATIVE_HEIGHT = 1080;
    private static final String DECLARED_FRAME_SIZE = "automator.declaredFrameSize";

    @Override
    public void runTest(ClientGameTestContext context) {
        if (!context.computeOnClient(client -> PackFrameCostTap.supported())) {
            throw new AssertionError("pack frame cost exists on Minecraft 26.4.1 only");
        }
        if (!Boolean.getBoolean("wormholes.test.packFrameCost")) {
            throw new AssertionError("run with --jvm-arg=-Dwormholes.test.packFrameCost=true");
        }
        List<Integer> counts = Arrays.stream(System.getProperty("wormholes.packFrameCost.counts", "0,1,4,12,16").split(","))
            .map(String::trim).map(Integer::parseInt).toList();
        int rounds = Integer.getInteger("wormholes.packFrameCost.rounds", 2);
        int frames = Integer.getInteger("wormholes.packFrameCost.frames", 240);
        boolean shared = Boolean.getBoolean("wormholes.packFrameCost.shared");
        List<Float> rects = Arrays.stream(System.getProperty("wormholes.packFrameCost.rects", "1").split(","))
            .map(String::trim).map(Float::parseFloat).toList();
        List<String> sizes = Arrays.stream(System.getProperty("wormholes.packFrameCost.sizes", NATIVE_WIDTH + "x" + NATIVE_HEIGHT).split(","))
            .map(String::trim).toList();
        ClientViewTestConfig.enableSeamless(false);
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            FabricConnection.of(world).waitForChunksDownload();
            ServerPlayer player = world.getServer().computeOnServer(server -> FabricConnection.of(world).getServerPlayer());
            world.getServer().runOnServer(server -> {
                server.overworld().getGameRules().set(GameRules.ADVANCE_TIME, false, server);
                server.overworld().getGameRules().set(GameRules.ADVANCE_WEATHER, false, server);
                server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set noon");
                server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "weather clear");
                player.setGameMode(GameType.CREATIVE);
                player.getAbilities().mayfly = true;
                player.getAbilities().flying = true;
                player.onUpdateAbilities();
                player.teleportTo(server.overworld(), player.getX(), player.getY() + 6.0D, player.getZ(), Set.of(), 30.0F, 10.0F, false);
            });
            context.runOnClient(client -> {
                client.options.setCameraType(CameraType.FIRST_PERSON);
                client.options.bobView().set(false);
                if (!ClientGui.hudHidden(client)) {
                    ClientGui.toggleHud(client);
                }
            });
            context.waitTicks(SETTLE_TICKS);
            String memory = context.computeOnClient(client -> PackFrameCostTap.memory());
            boolean pack = !"none".equals(memory);
            String environment = context.computeOnClient(client -> PortalBackends.decision().describe() + " window=" + client.getWindow().getWidth() + "x" + client.getWindow().getHeight());
            LOGGER.info("{} environment {} pack={} memory {}", LINE, environment, pack, memory);
            List<String> failures = new ArrayList<>();
            try {
                for (String size : sizes) {
                    String[] parts = size.split("x");
                    int width = Integer.parseInt(parts[0]);
                    int height = Integer.parseInt(parts[1]);
                    System.setProperty(DECLARED_FRAME_SIZE, width + "x" + height);
                    context.getInput().resizeWindow(width, height);
                    context.waitTicks(SETTLE_TICKS);
                    String resized = context.computeOnClient(client -> PackFrameCostTap.memory());
                    LOGGER.info("{} size={} memory {}", LINE, size, resized);
                    if (shared && pack) {
                        for (int count : counts) {
                            if (count > 0) {
                                appearance(context, size, count, failures);
                            }
                        }
                    }
                    for (int round = 1; round <= rounds; round++) {
                        for (float rect : rects) {
                            for (int count : counts) {
                                if (count > 0 && !pack) {
                                    continue;
                                }
                                window(context, size, round, count, shared, rect, frames, failures);
                            }
                        }
                    }
                }
            } finally {
                context.runOnClient(client -> PackFrameCostTap.configure(0, false, 1.0F, false));
                context.getInput().resizeWindow(NATIVE_WIDTH, NATIVE_HEIGHT);
                System.clearProperty(DECLARED_FRAME_SIZE);
            }
            LOGGER.info("{} done failures={}", LINE, failures);
            if (!failures.isEmpty()) {
                throw new AssertionError(String.join("; ", failures));
            }
            LOGGER.info("WORMHOLES_PACK_FRAME_COST_PASS");
        }
    }

    /**
     * The frame a view first shows with its pipeline prepared ahead: the shared pipeline is kept prepared with no frames drawn,
     * then count frames start; reports the worst of the first frames against the steady frames after them.
     */
    private static void appearance(ClientGameTestContext context, String size, int count, List<String> failures) {
        context.runOnClient(client -> PackFrameCostTap.configure(1, true, 1.0F, true));
        try {
            context.waitFor(client -> PackFrameCostTap.drawn() >= 1 || !PackFrameCostTap.failure().isEmpty(), TIMEOUT_TICKS);
        } catch (RuntimeException | AssertionError timeout) {
            failures.add("appearance views=" + count + " pipeline not prepared");
            return;
        }
        context.waitTicks(SETTLE_TICKS);
        String before = context.computeOnClient(client -> PackFrameCostTap.pipelines());
        context.runOnClient(client -> {
            CrossingHitchTap.start(false);
            CrossingHitchTap.phase("appear-" + count);
            CrossingHitchTap.recording(true);
            PackFrameCostTap.recording(true);
            PackFrameCostTap.configure(count, true, 1.0F, false);
        });
        context.waitFor(client -> CrossingHitchTap.frames() >= 120, TIMEOUT_TICKS * 4);
        context.waitTicks(4);
        List<CrossingHitchTap.Measured> measured = context.computeOnClient(client -> {
            PackFrameCostTap.recording(false);
            return CrossingHitchTap.stop();
        });
        List<long[]> extra = context.computeOnClient(client -> PackFrameCostTap.frames());
        long[] extraGpu = context.computeOnClient(client -> PackFrameCostTap.gpu()).stream().mapToLong(sample -> sample[1]).limit(12).toArray();
        String after = context.computeOnClient(client -> PackFrameCostTap.pipelines());
        long[] cpu = values(measured, sample -> sample.frame().cpuNanos());
        long[] first = Arrays.copyOfRange(cpu, 0, Math.min(10, cpu.length));
        long[] rest = Arrays.copyOfRange(cpu, Math.min(10, cpu.length), cpu.length);
        long[] extraCpu = extra.stream().mapToLong(sample -> sample[0]).toArray();
        long[] extraFirst = Arrays.copyOfRange(extraCpu, 0, Math.min(10, extraCpu.length));
        long compiles = measured.stream().mapToLong(sample -> sample.frame().compiles()).sum();
        long[] gpu = Arrays.stream(values(measured, CrossingHitchTap.Measured::gpuNanos)).toArray();
        long[] gpuFirst = Arrays.copyOfRange(gpu, 0, Math.min(10, gpu.length));
        LOGGER.info(String.format(Locale.ROOT, "%s appearance size=%s views=%d frameCpuFirst10[%s] frameCpuAfter[%s] extraCpuFirst10[%s]"
                + " frameGpuFirst10[%s] compiles=%d cpuSeries=%s extraSeries=%s gpuSeries=%s extraGpuSeries=%s pipelinesBefore={%s} after={%s}", LINE, size, count,
            stats(first), stats(rest), stats(extraFirst), stats(gpuFirst), compiles, millis(first), millis(extraFirst), millis(gpuFirst), millis(extraGpu), before, after));
    }

    private static void window(ClientGameTestContext context, String size, int round, int count, boolean shared, float rect, int frames,
                               List<String> failures) {
        context.runOnClient(client -> PackFrameCostTap.configure(count, shared, rect, false));
        String before = context.computeOnClient(client -> PackFrameCostTap.pipelines());
        if (count > 0) {
            int target = Math.min(count, shared ? 16 : 12);
            try {
                context.waitFor(client -> PackFrameCostTap.drawn() >= target || !PackFrameCostTap.failure().isEmpty(), TIMEOUT_TICKS);
            } catch (RuntimeException | AssertionError timeout) {
                failures.add("views=" + count + " drew " + context.computeOnClient(client -> PackFrameCostTap.drawn()) + " of " + target);
            }
        }
        context.waitTicks(SETTLE_TICKS);
        String failure = context.computeOnClient(client -> PackFrameCostTap.failure());
        if (!failure.isEmpty()) {
            failures.add("views=" + count + " " + failure);
            LOGGER.info("{} round={} views={} failure={}", LINE, round, count, failure);
            return;
        }
        String settled = context.computeOnClient(client -> PackFrameCostTap.pipelines());
        context.runOnClient(client -> {
            CrossingHitchTap.start(false);
            CrossingHitchTap.phase("views-" + count);
            CrossingHitchTap.recording(true);
            PackFrameCostTap.recording(true);
        });
        context.waitFor(client -> CrossingHitchTap.frames() >= frames, TIMEOUT_TICKS * 4);
        context.waitTicks(4);
        List<CrossingHitchTap.Measured> measured = context.computeOnClient(client -> {
            PackFrameCostTap.recording(false);
            return CrossingHitchTap.stop();
        });
        List<long[]> extra = context.computeOnClient(client -> PackFrameCostTap.frames());
        List<long[]> spans = context.computeOnClient(client -> PackFrameCostTap.gpu());
        long[] packGpu = spans.stream().mapToLong(sample -> sample[0]).toArray();
        long[] extraGpu = spans.stream().mapToLong(sample -> sample[1]).toArray();
        StringBuilder stages = new StringBuilder();
        String[] names = {"clears", "begin", "prepare", "deferred", "composite", "final"};
        for (int stage = 0; stage < names.length; stage++) {
            int index = 2 + stage;
            long[] values = spans.stream().filter(sample -> sample.length > index).mapToLong(sample -> sample[index]).toArray();
            stages.append(' ').append(names[stage]).append('[').append(stats(values)).append(']');
        }
        String after = context.computeOnClient(client -> PackFrameCostTap.pipelines());
        LOGGER.info("{} passes size={} round={} views={} rect={} {}", LINE, size, round, count, rect, context.computeOnClient(client -> PackFrameCostTap.passes()));
        long[] cpu = values(measured, sample -> sample.frame().cpuNanos());
        long[] gpu = Arrays.stream(values(measured, CrossingHitchTap.Measured::gpuNanos)).filter(value -> value >= 0L).toArray();
        long[] extraCpu = extra.stream().mapToLong(sample -> sample[0]).toArray();
        long drawnMin = extra.stream().mapToLong(sample -> sample[1]).min().orElse(0L);
        long drawnMax = extra.stream().mapToLong(sample -> sample[1]).max().orElse(0L);
        long waitingMax = extra.stream().mapToLong(sample -> sample[2]).max().orElse(0L);
        long compiles = measured.stream().mapToLong(sample -> sample.frame().compiles()).sum();
        LOGGER.info(String.format(Locale.ROOT, "%s size=%s round=%d views=%d shared=%s rect=%.3f frames=%d cpuMs[%s] frameGpuMs(n=%d)[%s]"
                + " levelPackGpuMs(n=%d)[%s] extraGpuMs[%s] stagesGpuMs{%s } extraCpuMs(n=%d)[%s] drawn=%d..%d waitingMax=%d compiles=%d"
                + " pipelinesBefore={%s} settled={%s} after={%s}",
            LINE, size, round, count, shared, rect, cpu.length, stats(cpu), gpu.length, stats(gpu), packGpu.length, stats(packGpu), stats(extraGpu),
            stages, extraCpu.length, stats(extraCpu), drawnMin, drawnMax, waitingMax, compiles, before, settled, after));
    }

    private static long[] values(List<CrossingHitchTap.Measured> measured, ToLongFunction<CrossingHitchTap.Measured> value) {
        return measured.stream().mapToLong(value).toArray();
    }

    private static String millis(long[] nanos) {
        StringBuilder text = new StringBuilder("[");
        for (long value : nanos) {
            text.append(String.format(Locale.ROOT, "%.1f ", value / 1.0E6D));
        }
        return text.toString().trim() + "]";
    }

    private static String stats(long[] nanos) {
        if (nanos.length == 0) {
            return "n/a";
        }
        long[] sorted = nanos.clone();
        Arrays.sort(sorted);
        double mean = Arrays.stream(sorted).average().orElse(0.0D);
        return String.format(Locale.ROOT, "p50=%.2f p95=%.2f max=%.2f mean=%.2f", sorted[sorted.length / 2] / 1.0E6D,
            sorted[Math.min(sorted.length - 1, (int) Math.floor(sorted.length * 0.95D))] / 1.0E6D, sorted[sorted.length - 1] / 1.0E6D, mean / 1.0E6D);
    }
}
