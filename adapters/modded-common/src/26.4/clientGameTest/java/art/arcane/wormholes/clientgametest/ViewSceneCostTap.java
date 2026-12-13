package art.arcane.wormholes.clientgametest;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.commands.GpuQueryPool;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;

/**
 * GPU and render-thread CPU time of the places a frame's plain views reach a shader pack's image: written into the pack's
 * scene before its translucents, their depth written before the pack's temporal pass, and composited after its final
 * pass. Device timestamps around each call, read from a ring once available. Render thread only.
 */
public final class ViewSceneCostTap {
    private static final int SLOTS = 8;
    private static final ThreadMXBean THREADS = ManagementFactory.getThreadMXBean();
    private static final GpuQueryPool[] POOLS = new GpuQueryPool[SLOTS];
    private static final boolean[] PENDING = new boolean[SLOTS];
    private static final boolean[] SCENE_WRITTEN = new boolean[SLOTS];
    private static final boolean[] DEPTH_WRITTEN = new boolean[SLOTS];
    private static final List<long[]> SAMPLES = new ArrayList<>();
    private static boolean recording;
    private static int slot;
    private static long sceneCpuStart;
    private static long compositeCpuStart;
    private static long sceneCpu;
    private static long depthCpuStart;
    private static long depthCpu;
    private static final long[] CPU = new long[SLOTS * 3];

    private ViewSceneCostTap() {
    }

    public static void start() {
        if (POOLS[0] == null) {
            for (int index = 0; index < SLOTS; index++) {
                POOLS[index] = RenderSystem.getDevice().createTimestampQueryPool(6);
            }
        }
        SAMPLES.clear();
        java.util.Arrays.fill(PENDING, false);
        recording = true;
    }

    public static void stop() {
        recording = false;
    }

    /**
     * Each finished frame: scene GPU ns, composite GPU ns, scene CPU ns, composite CPU ns, depth GPU ns, depth CPU ns; -1 for
     * a call the frame did not make.
     */
    public static List<long[]> samples() {
        poll();
        return List.copyOf(SAMPLES);
    }

    public static void sceneStarted() {
        if (!recording || PENDING[slot]) {
            return;
        }
        RenderSystem.getDevice().createCommandEncoder().writeTimestamp(POOLS[slot], 0);
        sceneCpuStart = THREADS.getCurrentThreadCpuTime();
    }

    public static void sceneEnded() {
        if (!recording || PENDING[slot] || sceneCpuStart == 0L) {
            return;
        }
        RenderSystem.getDevice().createCommandEncoder().writeTimestamp(POOLS[slot], 1);
        sceneCpu = THREADS.getCurrentThreadCpuTime() - sceneCpuStart;
        sceneCpuStart = 0L;
        SCENE_WRITTEN[slot] = true;
    }

    public static void depthStarted() {
        if (!recording || PENDING[slot]) {
            return;
        }
        RenderSystem.getDevice().createCommandEncoder().writeTimestamp(POOLS[slot], 4);
        depthCpuStart = THREADS.getCurrentThreadCpuTime();
    }

    public static void depthEnded() {
        if (!recording || PENDING[slot] || depthCpuStart == 0L) {
            return;
        }
        RenderSystem.getDevice().createCommandEncoder().writeTimestamp(POOLS[slot], 5);
        depthCpu = THREADS.getCurrentThreadCpuTime() - depthCpuStart;
        depthCpuStart = 0L;
        DEPTH_WRITTEN[slot] = true;
    }

    public static void compositeStarted() {
        if (!recording || PENDING[slot]) {
            return;
        }
        RenderSystem.getDevice().createCommandEncoder().writeTimestamp(POOLS[slot], 2);
        compositeCpuStart = THREADS.getCurrentThreadCpuTime();
    }

    public static void compositeEnded() {
        if (!recording || PENDING[slot] || compositeCpuStart == 0L) {
            return;
        }
        RenderSystem.getDevice().createCommandEncoder().writeTimestamp(POOLS[slot], 3);
        CPU[slot * 3] = SCENE_WRITTEN[slot] ? sceneCpu : -1L;
        CPU[slot * 3 + 1] = THREADS.getCurrentThreadCpuTime() - compositeCpuStart;
        CPU[slot * 3 + 2] = DEPTH_WRITTEN[slot] ? depthCpu : -1L;
        compositeCpuStart = 0L;
        PENDING[slot] = true;
        slot = (slot + 1) % SLOTS;
        poll();
    }

    private static void poll() {
        double period = RenderSystem.getDevice().getDeviceInfo().timestampPeriod();
        for (int index = 0; index < SLOTS; index++) {
            if (!PENDING[index]) {
                continue;
            }
            OptionalLong[] values = POOLS[index].getValues(0, 6);
            boolean scene = SCENE_WRITTEN[index];
            boolean depth = DEPTH_WRITTEN[index];
            if (values[2].isEmpty() || values[3].isEmpty() || scene && (values[0].isEmpty() || values[1].isEmpty())
                || depth && (values[4].isEmpty() || values[5].isEmpty())) {
                continue;
            }
            long sceneGpu = scene ? Math.max(0L, Math.round((values[1].getAsLong() - values[0].getAsLong()) * period)) : -1L;
            long compositeGpu = Math.max(0L, Math.round((values[3].getAsLong() - values[2].getAsLong()) * period));
            long depthGpu = depth ? Math.max(0L, Math.round((values[5].getAsLong() - values[4].getAsLong()) * period)) : -1L;
            SAMPLES.add(new long[] {sceneGpu, compositeGpu, CPU[index * 3], CPU[index * 3 + 1], depthGpu, CPU[index * 3 + 2]});
            PENDING[index] = false;
            SCENE_WRITTEN[index] = false;
            DEPTH_WRITTEN[index] = false;
        }
    }
}
