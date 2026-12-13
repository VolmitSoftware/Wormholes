package art.arcane.wormholes.clientgametest;

import art.arcane.optics.render.counters.FrameSnapshot;
import art.arcane.wormholes.modded.client.render.ClientPortalRenderer;
import com.google.gson.JsonObject;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicLong;

/**
 * What Metal Shaders does under a window of portal frames: pipeline variant compiles it ran (counted by
 * {@code MetalVariantCompileTap}), the ones that failed and on which pipelines, its own compile statistics, and from its
 * GPU timeline (with {@code -Dmcopt.metal.gpuTimes=true}) how many command buffers presented a frame and the GPU time of
 * each. Also the render thread's whole-frame CPU time between finished portal frames. Inert without Metal Shaders.
 */
public final class MetalBenchTap {
    private static final String PIPELINE = "mcopt.metal.MetalPipeline";
    private static final String GPU_TIMES = "mcopt.metal.GpuTimes";
    private static final AtomicLong RENDER_ATTEMPTS = new AtomicLong();
    private static final AtomicLong RENDER_BUILT = new AtomicLong();
    private static final AtomicLong OTHER_ATTEMPTS = new AtomicLong();
    private static final AtomicLong OTHER_BUILT = new AtomicLong();
    private static final ThreadMXBean THREADS = ManagementFactory.getThreadMXBean();
    private static long lastFrameCpu = -1L;
    private static final List<Long> FRAME_CPU = new ArrayList<>();
    private static final List<FrameSnapshot> FRAMES = new ArrayList<>();
    private static boolean recording;
    private static final List<Long> PROJECTION_TICKS = new ArrayList<>();
    private static long projectionTickStarted = -1L;
    private static volatile boolean recordingTicks;
    private static final List<Long> VIEW_TICKS = new ArrayList<>();
    private static long viewTickStarted = -1L;

    private MetalBenchTap() {
    }

    /** A variant compile is about to build its libraries on the current thread. */
    public static void compileStarted() {
        if ("Render thread".equals(Thread.currentThread().getName())) {
            RENDER_ATTEMPTS.incrementAndGet();
        } else {
            OTHER_ATTEMPTS.incrementAndGet();
        }
    }

    /** A variant compile finished with a pipeline state. */
    public static void compileBuilt() {
        if ("Render thread".equals(Thread.currentThread().getName())) {
            RENDER_BUILT.incrementAndGet();
        } else {
            OTHER_BUILT.incrementAndGet();
        }
    }

    /** The projection service tick starts on the server thread. */
    public static void projectionTickStarted() {
        projectionTickStarted = THREADS.getCurrentThreadCpuTime();
    }

    /** The projection service tick returns; its server-thread CPU time joins the window while one is recorded. */
    public static void projectionTickFinished() {
        if (projectionTickStarted >= 0L && recordingTicks) {
            long spent = THREADS.getCurrentThreadCpuTime() - projectionTickStarted;
            synchronized (PROJECTION_TICKS) {
                PROJECTION_TICKS.add(spent);
            }
        }
        projectionTickStarted = -1L;
    }

    /** The client's streamed views start their tick: block entities, emission and particles. */
    public static void viewTickStarted() {
        viewTickStarted = THREADS.getCurrentThreadCpuTime();
    }

    /** The views' tick returns; its render-thread CPU time joins the window while one is recorded. */
    public static void viewTickFinished() {
        if (viewTickStarted >= 0L && recordingTicks) {
            VIEW_TICKS.add(THREADS.getCurrentThreadCpuTime() - viewTickStarted);
        }
        viewTickStarted = -1L;
    }

    static List<Long> viewTicks() {
        return List.copyOf(VIEW_TICKS);
    }

    static List<Long> projectionTicks() {
        synchronized (PROJECTION_TICKS) {
            return List.copyOf(PROJECTION_TICKS);
        }
    }

    /** One portal frame finished on the render thread. */
    public static void frameFinished(FrameSnapshot frame) {
        long now = THREADS.getCurrentThreadCpuTime();
        if (recording && lastFrameCpu >= 0L) {
            FRAME_CPU.add(now - lastFrameCpu);
        }
        if (recording) {
            FRAMES.add(frame);
        }
        lastFrameCpu = now;
    }

    static boolean installed() {
        return MetalBenchTap.class.getClassLoader().getResource(PIPELINE.replace('.', '/') + ".class") != null;
    }

    /** Whether Metal Shaders shades the streamed views. */
    static boolean shaded() {
        return ClientPortalRenderer.instance().streamedShadingActive();
    }

    /** The counters as they stand, to subtract from a later {@link #mark()}. */
    static Mark mark() {
        return new Mark(RENDER_ATTEMPTS.get(), RENDER_BUILT.get(), OTHER_ATTEMPTS.get(), OTHER_BUILT.get(), failedVariants(), retired());
    }

    static void record(boolean on) {
        recording = on;
        recordingTicks = on;
        if (on) {
            synchronized (PROJECTION_TICKS) {
                PROJECTION_TICKS.clear();
            }
            VIEW_TICKS.clear();
            FRAME_CPU.clear();
            FRAMES.clear();
            lastFrameCpu = -1L;
        }
    }

    static List<Long> frameCpu() {
        return List.copyOf(FRAME_CPU);
    }

    static List<FrameSnapshot> frames() {
        return List.copyOf(FRAMES);
    }

    /** Render-thread variant compiles between two marks that did not end with a pipeline state. */
    static long failedCompiles(Mark from, Mark to) {
        return (to.renderAttempts - from.renderAttempts) - (to.renderBuilt - from.renderBuilt);
    }

    static long renderCompiles(Mark from, Mark to) {
        return to.renderAttempts - from.renderAttempts;
    }

    /** Pipelines Metal Shaders gave up a variant for this session, by name. */
    @SuppressWarnings("unchecked")
    static Set<String> failedVariants() {
        try {
            Field field = Class.forName(PIPELINE, true, MetalBenchTap.class.getClassLoader()).getDeclaredField("FAILED_VARIANTS");
            field.setAccessible(true);
            return new TreeSet<>((Set<String>) field.get(null));
        } catch (ReflectiveOperationException absent) {
            return Set.of();
        }
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> compileStats() {
        try {
            Method method = Class.forName(PIPELINE, true, MetalBenchTap.class.getClassLoader()).getDeclaredMethod("compileStats");
            method.setAccessible(true);
            return (Map<String, Object>) method.invoke(null);
        } catch (ReflectiveOperationException absent) {
            return Map.of();
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> gpuSnapshot() {
        try {
            Method method = Class.forName(GPU_TIMES, true, MetalBenchTap.class.getClassLoader()).getMethod("snapshot", Map.class);
            return (Map<String, Object>) method.invoke(null, Map.of());
        } catch (ReflectiveOperationException absent) {
            return Map.of();
        }
    }

    private static int retired() {
        Object start = gpuSnapshot().get("gpuEndNs");
        return start instanceof long[] ends ? ends.length : -1;
    }

    /**
     * The window between two marks as JSON: compiles, failures, failed pipeline names, and from the GPU timeline the
     * command buffers retired, those that presented, and the GPU time per presenting buffer (median and max, nanoseconds).
     */
    static JsonObject window(Mark from, Mark to, long frames) {
        JsonObject json = new JsonObject();
        json.addProperty("portalFrames", frames);
        json.addProperty("renderThreadCompiles", renderCompiles(from, to));
        json.addProperty("renderThreadFailedCompiles", failedCompiles(from, to));
        json.addProperty("otherThreadCompiles", to.otherAttempts - from.otherAttempts);
        json.addProperty("otherThreadFailedCompiles", (to.otherAttempts - from.otherAttempts) - (to.otherBuilt - from.otherBuilt));
        Set<String> newlyFailed = new TreeSet<>(to.failed);
        newlyFailed.removeAll(from.failed);
        json.addProperty("failedVariants", String.join(",", to.failed));
        json.addProperty("newlyFailedVariants", String.join(",", newlyFailed));
        Map<String, Object> gpu = gpuSnapshot();
        if (gpu.get("gpuStartNs") instanceof long[] starts && gpu.get("gpuEndNs") instanceof long[] ends
            && gpu.get("presenting") instanceof boolean[] presenting && from.retired >= 0) {
            int first = Math.min(from.retired, ends.length);
            int last = Math.min(to.retired, ends.length);
            long presents = 0L;
            List<Long> spans = new ArrayList<>();
            for (int index = first; index < last; index++) {
                if (presenting[index]) {
                    presents++;
                }
                spans.add(ends[index] - starts[index]);
            }
            spans.sort(Long::compare);
            json.addProperty("commandBuffers", last - first);
            json.addProperty("presentingCommandBuffers", presents);
            json.addProperty("gpuNanosPerBufferMedian", spans.isEmpty() ? 0L : spans.get(spans.size() / 2));
            json.addProperty("gpuNanosPerBufferMax", spans.isEmpty() ? 0L : spans.get(spans.size() - 1));
            long total = 0L;
            for (long span : spans) {
                total += span;
            }
            json.addProperty("gpuNanosPerPortalFrame", frames == 0L ? 0L : total / frames);
        } else {
            json.addProperty("commandBuffers", "unavailable");
        }
        return json;
    }

    record Mark(long renderAttempts, long renderBuilt, long otherAttempts, long otherBuilt, Set<String> failed, int retired) {
    }
}
