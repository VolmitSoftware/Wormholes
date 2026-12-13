package art.arcane.wormholes.clientgametest;

import art.arcane.wormholes.modded.client.ClientRenderAccess;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.components.toasts.AdvancementToast;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.invoke.MethodHandles;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static art.arcane.wormholes.clientgametest.SeamlessScenario.assertTrue;

/**
 * Measures the worst frame of render-thread CPU time and GPU time while standing still beside a lit Nether frame, while
 * settling in front of it as its destination is prepared (the approach), and while crossing it and for two seconds
 * after, in both directions, over several repetitions in one world. Each frame is split into the client tick,
 * the game and level render, client light updates and the portal renderer, with the pipelines compiled in it and the
 * integrated server's thread CPU and tick time and any GC pause in it. Approach and crossing windows' worst frames must
 * stay within the standing bar: the standing windows' worst frame, leaving out the single worst window, plus the spread
 * of the rest; that worst window is reported as a spike and fails the test when the portal renderer explains it. With
 * Sodium no frame from the level swap on may show a never-built section where a ray from the camera first meets a block,
 * so a crossing cannot trade its hitch for holes in the arrival terrain. Run by name: gametest.py CrossingHitch;
 * {@code -Dwormholes.test.crossingHitchRuns} sets the repetitions.
 */
public final class CrossingHitchClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("WormholesClientGameTest");
    private static final int STAND_TICKS = 80;
    private static final int AFTER_TICKS = 40;
    private static final int SETTLE_TICKS = 40;
    private static final int FRAMERATE = 120;
    private static final int TOP = 5;
    private static final String OPENGL = "OpenGL";

    @Override
    public void runTest(ClientGameTestContext context) {
        int runs = Integer.getInteger("wormholes.test.crossingHitchRuns", 5);
        boolean hidden = context.computeOnClient(minecraft -> ClientGui.hudHidden(minecraft));
        ClientViewTestConfig.enableSeamless(true);
        List<CrossingHitchTap.Measured> frames;
        String backend;
        try (TestSingleplayerContext world = context.worldBuilder().adjustSettings(settings -> settings.setAllowCommands(true)).create()) {
            FabricSeamlessClient client = new FabricSeamlessClient(context, FabricConnection.of(world));
            SeamlessScenario.join(client);
            SeamlessScenario.assertSeamlessNegotiated(client);
            NetherCrossingScene.options(context);
            context.runOnClient(minecraft -> minecraft.options.framerateLimit().set(FRAMERATE));
            NetherCrossingScene.build(client, world);
            backend = context.computeOnClient(minecraft -> ClientRenderAccess.backendName());
            boolean portals = !OPENGL.equals(backend);
            loadCrossingTaps();
            context.runOnClient(minecraft -> CrossingHitchTap.start(portals));
            try {
                for (int run = 1; run <= runs; run++) {
                    String prefix = "r" + run + "-";
                    world.getServer().runOnServer(server -> {
                        ServerPlayer player = FabricConnection.of(world).getServerPlayer();
                        player.teleportTo(server.overworld(), NetherCrossingScene.FRONT.x, NetherCrossingScene.FRONT.y, NetherCrossingScene.FRONT.z, Set.of(),
                            180.0F, 0.0F, false);
                    });
                    client.waitFor(minecraft -> minecraft.player.level().dimension() == Level.OVERWORLD
                        && minecraft.player.position().distanceTo(NetherCrossingScene.FRONT) < 0.5D, 1200);
                    client.lookAt(180.0F, 0.0F);
                    record(client, prefix + "approach-overworld", () -> client.waitTicks(SETTLE_TICKS));
                    record(client, prefix + "stand-overworld", () -> client.waitTicks(STAND_TICKS));
                    record(client, prefix + "cross-out", () -> {
                        NetherCrossingScene.cross(context, client, options -> options.keyUp, Level.NETHER);
                        client.waitTicks(AFTER_TICKS);
                    });
                    float reverse = client.computeOnClient(minecraft -> minecraft.player.getYRot() + 180.0F);
                    client.lookAt(reverse, 0.0F);
                    record(client, prefix + "approach-nether", () -> client.waitTicks(SETTLE_TICKS));
                    record(client, prefix + "stand-nether", () -> client.waitTicks(STAND_TICKS));
                    record(client, prefix + "cross-back", () -> {
                        NetherCrossingScene.cross(context, client, options -> options.keyUp, Level.OVERWORLD);
                        client.waitTicks(AFTER_TICKS);
                    });
                }
            } finally {
                frames = context.computeOnClient(minecraft -> CrossingHitchTap.stop());
            }
        } finally {
            context.runOnClient(minecraft -> {
                if (ClientGui.hudHidden(minecraft) != hidden) {
                    ClientGui.toggleHud(minecraft);
                }
            });
            context.restoreDefaultGameOptions();
        }
        List<String> compiled = context.computeOnClient(minecraft -> PipelineCompiles.recorded());
        for (int index = 0; index < compiled.size(); index++) {
            LOGGER.info("WORMHOLES_CROSSING_HITCH_COMPILE index={} {}", index, compiled.get(index));
        }
        List<String> failures = analyze(frames, backend);
        assertTrue(failures.isEmpty(), "crossing frames were worse than standing still or showed holes: " + String.join("; ", failures));
    }

    /**
     * Other tests' crossing taps run inside the swap frame; loading them there would bill the harness to the crossing. The
     * fresh world's first Nether arrival also shows the session's first advancement toast, whose class load is vanilla's,
     * not the crossing's; its drawing stays measured.
     */
    private static void loadCrossingTaps() {
        MethodHandles.Lookup lookup = MethodHandles.lookup();
        try {
            lookup.ensureInitialized(LookContinuityTravelTap.class);
            lookup.ensureInitialized(ArrivalPlacementTap.class);
            lookup.ensureInitialized(ArrivalPlacementTap.Arrival.class);
            lookup.ensureInitialized(ArrivalPlacementTap.Placement.class);
            lookup.ensureInitialized(AdvancementToast.class);
            lookup.ensureInitialized(TravelTap.ScalePacket.class);
        } catch (IllegalAccessException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static void record(FabricSeamlessClient client, String phase, Runnable workload) {
        client.runOnClient(minecraft -> {
            CrossingHitchTap.phase(phase);
            CrossingHitchTap.recording(true);
        });
        try {
            workload.run();
        } finally {
            client.runOnClient(minecraft -> CrossingHitchTap.recording(false));
        }
    }

    private static List<String> analyze(List<CrossingHitchTap.Measured> frames, String backend) {
        Map<String, List<CrossingHitchTap.Measured>> phases = new LinkedHashMap<>();
        for (CrossingHitchTap.Measured frame : frames) {
            phases.computeIfAbsent(frame.frame().phase(), ignored -> new ArrayList<>()).add(frame);
        }
        Comparator<CrossingHitchTap.Measured> cpu = Comparator.comparingLong(frame -> frame.frame().cpuNanos());
        Comparator<CrossingHitchTap.Measured> gpu = Comparator.comparingLong(CrossingHitchTap.Measured::gpuNanos);
        List<Standing> standCpu = new ArrayList<>();
        List<Standing> standGpu = new ArrayList<>();
        List<Standing> standServer = new ArrayList<>();
        Map<String, double[]> worst = new LinkedHashMap<>();
        List<String> holes = new ArrayList<>();
        for (Map.Entry<String, List<CrossingHitchTap.Measured>> entry : phases.entrySet()) {
            List<CrossingHitchTap.Measured> list = entry.getValue();
            CrossingHitchTap.Measured worstCpu = CrossingHitchTap.worst(list, 1, cpu).getFirst();
            CrossingHitchTap.Measured worstGpu = CrossingHitchTap.worst(list, 1, gpu).getFirst();
            int gpuFrames = 0;
            int swap = -1;
            int holeFrames = 0;
            int holesMax = -1;
            long gcMax = 0L;
            int compiles = 0;
            int arrivalBuilds = 0;
            int streamedBuilds = 0;
            CrossingHitchTap.Measured slowestTick = list.getFirst();
            for (CrossingHitchTap.Measured frame : list) {
                if (frame.frame().serverTickMaxNanos() > slowestTick.frame().serverTickMaxNanos()) {
                    slowestTick = frame;
                }
                gcMax = Math.max(gcMax, frame.frame().gcPauseMillis());
                compiles += frame.frame().compiles();
                if (frame.gpuNanos() >= 0L) {
                    gpuFrames++;
                }
                if (swap < 0 && frame.frame().levelSwapped()) {
                    swap = frame.frame().index();
                    LOGGER.info("WORMHOLES_CROSSING_HITCH_SWAP phase={} swapFrame={} {}", entry.getKey(), swap, frame.line());
                }
                boolean arrived = swap >= 0 || !entry.getKey().contains("-cross-");
                if (arrived && frame.frame().holes() > 0) {
                    holeFrames++;
                    LOGGER.info("WORMHOLES_CROSSING_HITCH_HOLES phase={} swapFrame={} {}", entry.getKey(), swap, frame.line());
                }
                if (arrived) {
                    holesMax = Math.max(holesMax, frame.frame().holes());
                }
                if (swap >= 0) {
                    arrivalBuilds += frame.frame().localFirstBuilds();
                    streamedBuilds += frame.frame().localStreamedBuilds();
                }
            }
            if (arrivalBuilds > 0 && !OPENGL.equals(backend)) {
                holes.add(String.format(Locale.ROOT, "%s compiled %d sections of the views rooted in the arrival level for the first time after the swap, sections they held before it",
                    entry.getKey(), arrivalBuilds));
            }
            if (holeFrames > 0) {
                holes.add(String.format(Locale.ROOT, "%s showed holes in %d frames, at most %d samples", entry.getKey(), holeFrames, holesMax));
            }
            double cpuMs = worstCpu.frame().cpuNanos() / 1.0E6D;
            double gpuMs = worstGpu.gpuNanos() < 0L ? -1.0D : worstGpu.gpuNanos() / 1.0E6D;
            double serverMs = slowestTick.frame().serverTickMaxNanos() / 1.0E6D;
            LOGGER.info("WORMHOLES_CROSSING_HITCH_SERVER phase={} swapFrame={} {}", entry.getKey(), swap, slowestTick.line());
            worst.put(entry.getKey(), new double[] {cpuMs, gpuMs, serverMs});
            LOGGER.info("WORMHOLES_CROSSING_HITCH backend={} phase={} frames={} gpuFrames={} swapFrame={} holesMax={} arrivalBuilds={} streamedBuilds={} worstCpuMs={} worstGpuMs={} serverTickMaxMs={} gcMaxMs={} compiles={} gpuClock={}",
                backend, entry.getKey(), list.size(), gpuFrames, swap, holesMax, arrivalBuilds, streamedBuilds, fmt(cpuMs), fmt(gpuMs), fmt(serverMs), gcMax, compiles, FrameGpuClock.mode());
            for (CrossingHitchTap.Measured frame : CrossingHitchTap.worst(list, TOP, cpu)) {
                LOGGER.info("WORMHOLES_CROSSING_HITCH_CPU phase={} swapFrame={} {}", entry.getKey(), swap, frame.line());
            }
            for (CrossingHitchTap.Measured frame : CrossingHitchTap.worst(list, TOP, gpu)) {
                if (frame.gpuNanos() >= 0L) {
                    LOGGER.info("WORMHOLES_CROSSING_HITCH_GPU phase={} swapFrame={} {}", entry.getKey(), swap, frame.line());
                }
            }
            if (entry.getKey().contains("-stand-")) {
                standCpu.add(new Standing(entry.getKey(), cpuMs, worstCpu));
                standServer.add(new Standing(entry.getKey(), serverMs, slowestTick));
                if (gpuMs >= 0.0D) {
                    standGpu.add(new Standing(entry.getKey(), gpuMs, worstGpu));
                }
            }
        }
        List<String> failures = new ArrayList<>(holes);
        double cpuBar = bar("CPU", standCpu, failures);
        double gpuBar = standGpu.isEmpty() ? -1.0D : bar("GPU", standGpu, failures);
        double serverBar = bar("server tick", standServer, failures);
        LOGGER.info("WORMHOLES_CROSSING_HITCH_BAR backend={} cpuBarMs={} gpuBarMs={} serverTickBarMs={} standingWindows={}", backend, fmt(cpuBar),
            gpuBar < 0.0D ? "n/a" : fmt(gpuBar), fmt(serverBar), standCpu.size());
        for (Map.Entry<String, double[]> entry : worst.entrySet()) {
            if (entry.getKey().contains("-stand-")) {
                continue;
            }
            if (entry.getValue()[0] > cpuBar) {
                failures.add(String.format(Locale.ROOT, "%s worst CPU frame %.2f ms over the standing bar %.2f ms", entry.getKey(), entry.getValue()[0], cpuBar));
            }
            if (gpuBar >= 0.0D && entry.getValue()[1] > gpuBar) {
                failures.add(String.format(Locale.ROOT, "%s worst GPU frame %.2f ms over the standing bar %.2f ms", entry.getKey(), entry.getValue()[1], gpuBar));
            }
            if (entry.getValue()[2] > serverBar) {
                failures.add(String.format(Locale.ROOT, "%s worst server tick %.2f ms over the standing bar %.2f ms", entry.getKey(), entry.getValue()[2], serverBar));
            }
        }
        return failures;
    }

    /**
     * The worst standing frame across the standing windows, without the single worst window, plus the spread of the
     * remaining windows' worst frames. The worst window is reported as a spike: when its excess over the bar lies in the
     * portal renderer's own time, standing still hitched in Wormholes and the test fails; a GC pause that covers the
     * excess is reported as such.
     */
    private static double bar(String measure, List<Standing> windows, List<String> failures) {
        List<Standing> sorted = new ArrayList<>(windows);
        sorted.sort(Comparator.comparingDouble(Standing::millis).reversed());
        Standing spike = sorted.getFirst();
        List<Standing> rest = sorted.size() > 1 ? sorted.subList(1, sorted.size()) : sorted;
        double high = rest.getFirst().millis();
        double low = rest.getLast().millis();
        double bar = high + (high - low);
        if (spike.millis() > bar) {
            double excess = spike.millis() - bar;
            CrossingHitchTap.Measured frame = spike.frame();
            String cause = frame.portalCpuNanos() / 1.0E6D >= excess ? "wormholes" : frame.frame().gcPauseMillis() >= excess ? "gc" : "unattributed";
            LOGGER.info("WORMHOLES_CROSSING_HITCH_STANDING_SPIKE measure={} phase={} ms={} barMs={} cause={} {}", measure, spike.phase(), fmt(spike.millis()),
                fmt(bar), cause, frame.line());
            if (cause.equals("wormholes")) {
                failures.add(String.format(Locale.ROOT, "%s standing %s spike %.2f ms over the bar %.2f ms in the portal renderer", spike.phase(), measure,
                    spike.millis(), bar));
            }
        }
        return bar;
    }

    private record Standing(String phase, double millis, CrossingHitchTap.Measured frame) {
    }

    private static String fmt(double value) {
        return String.format(Locale.ROOT, "%.2f", value);
    }
}
