package art.arcane.wormholes.clientgametest;

import art.arcane.optics.render.counters.FramePhase;
import art.arcane.optics.render.counters.FrameSnapshot;
import art.arcane.optics.render.counters.GpuSpan;
import art.arcane.optics.render.counters.GpuTiming;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.commands.GpuQueryPool;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.OptionalLong;

/**
 * Per-frame cost of the portal views on the render thread and the GPU: whole-frame thread CPU, the client tick and the
 * Wormholes client tick inside it, the level render, the portal renderer's own counters and phases, and the device time
 * of the whole frame from timestamps written at its start and end. With {@link #suppress} on, the renderer's frame
 * preparation is replaced by its discard path, so the same camera renders the same world with no view drawn.
 * Render thread only.
 */
public final class PortalCostTap {
    private static final ThreadMXBean THREADS = ManagementFactory.getThreadMXBean();
    private static final int SLOTS = 8;
    private static final GpuQueryPool[] POOLS = new GpuQueryPool[SLOTS];
    private static final int[] SLOT_FRAME = new int[SLOTS];
    private static final boolean[] PENDING = new boolean[SLOTS];
    private static final List<Frame> FRAMES = new ArrayList<>();
    private static boolean active;
    private static boolean suppressed;
    private static int remaining;
    private static int next;
    private static boolean slotOpen;
    private static long frameStarted;
    private static long tickStarted;
    private static long tickCpu;
    private static int ticks;
    private static long wormholesStarted;
    private static long wormholesCpu;
    private static long levelStarted;
    private static long levelCpu;
    private static FrameSnapshot portal;
    /** Times each call of the Wormholes client tick and the frame's main steps when {@code wormholes.portalCost.parts} is set. */
    static final boolean TICK_PARTS = Boolean.getBoolean("wormholes.portalCost.parts");
    static final String[] FRAME_PART_NAMES = {"extract", "render", "submit", "present", "acquire", "limiter"};
    private static final long[] FRAME_PART_CPU = new long[FRAME_PART_NAMES.length];
    private static long framePartStarted;
    private static int windowFrames;
    static final String[] TICK_PART_NAMES = {"outbound.flush", "renderer.finishBuilds", "seamlessTravel.tick", "arrivals.tick",
        "viewTick.tick", "localMeshes.update", "meshViews.update", "meshViews.tick", "reflections.tick", "attach",
        "surface.refreshLight", "registerDebugEntry"};
    private static final long[] TICK_PART_CPU = new long[TICK_PART_NAMES.length];
    private static long partStarted;
    private static int windowTicks;

    private PortalCostTap() {
    }

    /** One frame: thread CPU in nanoseconds, client ticks run in it, the portal renderer's snapshot (or null) and the frame's GPU nanoseconds (-1 unread). */
    public record Frame(long cpuNanos, long tickNanos, int ticks, long wormholesTickNanos, long levelNanos, FrameSnapshot portal, long[] gpuNanos) {
        long gpu() {
            return gpuNanos[0];
        }

        long portalCpu() {
            return portal == null ? 0L : portal.cpuTotalNanos();
        }

        long portalPhase(FramePhase phase) {
            return portal == null ? 0L : portal.cpuNanos(phase);
        }

        long portalGpu() {
            return portal == null || portal.gpuTiming() != GpuTiming.MEASURED ? -1L : portal.gpuTotalNanos();
        }

        long portalSpan(GpuSpan span) {
            return portal == null || portal.gpuTiming() != GpuTiming.MEASURED ? -1L : portal.gpuNanos(span);
        }
    }

    /** Records the next {@code frames} finished frames. */
    static void start(int frames) {
        if (POOLS[0] == null) {
            for (int slot = 0; slot < SLOTS; slot++) {
                POOLS[slot] = RenderSystem.getDevice().createTimestampQueryPool(2);
            }
        }
        FRAMES.clear();
        Arrays.fill(PENDING, false);
        Arrays.fill(TICK_PART_CPU, 0L);
        Arrays.fill(FRAME_PART_CPU, 0L);
        windowTicks = 0;
        windowFrames = 0;
        slotOpen = false;
        frameStarted = 0L;
        remaining = frames;
        active = true;
    }

    static boolean recorded() {
        return remaining <= 0 && Arrays.equals(PENDING, new boolean[SLOTS]);
    }

    static List<Frame> stop() {
        active = false;
        poll();
        return List.copyOf(FRAMES);
    }

    static void suppress(boolean on) {
        suppressed = on;
    }

    public static boolean suppressed() {
        return suppressed;
    }

    public static boolean counting() {
        return active;
    }

    public static void frameStarted() {
        if (!active) {
            return;
        }
        poll();
        if (remaining <= 0) {
            return;
        }
        frameStarted = THREADS.getCurrentThreadCpuTime();
        tickCpu = 0L;
        ticks = 0;
        wormholesCpu = 0L;
        levelCpu = 0L;
        portal = null;
        if (!PENDING[next]) {
            RenderSystem.getDevice().createCommandEncoder().writeTimestamp(POOLS[next], 0);
            slotOpen = true;
        }
    }

    public static void frameEnded() {
        if (!active || frameStarted == 0L) {
            return;
        }
        long cpu = THREADS.getCurrentThreadCpuTime() - frameStarted;
        frameStarted = 0L;
        long[] gpu = {-1L};
        if (slotOpen) {
            RenderSystem.getDevice().createCommandEncoder().writeTimestamp(POOLS[next], 1);
            PENDING[next] = true;
            SLOT_FRAME[next] = FRAMES.size();
            next = (next + 1) % SLOTS;
            slotOpen = false;
        }
        FRAMES.add(new Frame(cpu, tickCpu, ticks, wormholesCpu, levelCpu, portal, gpu));
        windowFrames++;
        remaining--;
    }

    public static void tickStarted() {
        if (frameStarted != 0L) {
            tickStarted = THREADS.getCurrentThreadCpuTime();
        }
    }

    public static void tickEnded() {
        if (frameStarted != 0L && tickStarted != 0L) {
            tickCpu += THREADS.getCurrentThreadCpuTime() - tickStarted;
            ticks++;
            tickStarted = 0L;
        }
    }

    public static void wormholesTickStarted() {
        if (frameStarted != 0L) {
            wormholesStarted = THREADS.getCurrentThreadCpuTime();
        }
    }

    public static void wormholesTickEnded() {
        if (frameStarted != 0L && wormholesStarted != 0L) {
            wormholesCpu += THREADS.getCurrentThreadCpuTime() - wormholesStarted;
            wormholesStarted = 0L;
            windowTicks++;
        }
    }

    public static void partStarted() {
        if (TICK_PARTS && frameStarted != 0L && wormholesStarted != 0L) {
            partStarted = THREADS.getCurrentThreadCpuTime();
        }
    }

    public static void partEnded(int part) {
        if (TICK_PARTS && partStarted != 0L) {
            TICK_PART_CPU[part] += THREADS.getCurrentThreadCpuTime() - partStarted;
            partStarted = 0L;
        }
    }

    public static void framePartStarted() {
        if (TICK_PARTS && frameStarted != 0L) {
            framePartStarted = THREADS.getCurrentThreadCpuTime();
        }
    }

    public static void framePartEnded(int part) {
        if (TICK_PARTS && framePartStarted != 0L) {
            FRAME_PART_CPU[part] += THREADS.getCurrentThreadCpuTime() - framePartStarted;
            framePartStarted = 0L;
        }
    }

    /** Thread CPU nanoseconds per recorded frame of each timed frame step in the window, by {@link #FRAME_PART_NAMES}. */
    static long[] frameParts() {
        long[] perFrame = new long[FRAME_PART_CPU.length];
        for (int part = 0; part < perFrame.length; part++) {
            perFrame[part] = windowFrames == 0 ? 0L : FRAME_PART_CPU[part] / windowFrames;
        }
        return perFrame;
    }

    /** Thread CPU nanoseconds per Wormholes client tick of each timed call in the window, by {@link #TICK_PART_NAMES}. */
    static long[] tickParts() {
        long[] perTick = new long[TICK_PART_CPU.length];
        for (int part = 0; part < perTick.length; part++) {
            perTick[part] = windowTicks == 0 ? 0L : TICK_PART_CPU[part] / windowTicks;
        }
        return perTick;
    }

    public static void levelStarted() {
        if (frameStarted != 0L) {
            levelStarted = THREADS.getCurrentThreadCpuTime();
        }
    }

    public static void levelEnded() {
        if (frameStarted != 0L && levelStarted != 0L) {
            levelCpu += THREADS.getCurrentThreadCpuTime() - levelStarted;
            levelStarted = 0L;
        }
    }

    public static void portalFrame(FrameSnapshot frame) {
        if (frameStarted != 0L) {
            portal = frame;
        }
    }

    private static void poll() {
        double period = RenderSystem.getDevice().getDeviceInfo().timestampPeriod();
        for (int slot = 0; slot < SLOTS; slot++) {
            if (!PENDING[slot]) {
                continue;
            }
            OptionalLong[] values = POOLS[slot].getValues(0, 2);
            if (values[0].isPresent() && values[1].isPresent()) {
                int frame = SLOT_FRAME[slot];
                if (frame < FRAMES.size()) {
                    FRAMES.get(frame).gpuNanos()[0] = Math.max(0L, Math.round((values[1].getAsLong() - values[0].getAsLong()) * period));
                }
                PENDING[slot] = false;
            }
        }
    }
}
