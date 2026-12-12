package art.arcane.wormholes.modded.client.render;

import art.arcane.optics.aperture.ApertureCoverage;
import art.arcane.wormholes.modded.client.WormholesClientConfig;
import art.arcane.optics.render.counters.FrameCounters;
import art.arcane.optics.render.counters.FramePhase;
import art.arcane.optics.render.counters.FrameSnapshot;
import art.arcane.optics.render.counters.FrameWindow;
import art.arcane.optics.render.counters.GpuSpan;
import art.arcane.optics.render.counters.GpuTiming;
import art.arcane.optics.render.counters.WindowStat;
import art.arcane.wormholes.modded.client.ClientViewDebugEntry;
import com.mojang.renderpearl.api.commands.RenderPass;
import net.minecraft.client.Minecraft;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.ToLongFunction;

/**
 * Per-frame counters for the portal passes, draws and render-thread time of streamed views, plus GPU time where the
 * device has timestamp queries. Counting runs only while the Wormholes detail entry is on the debug screen; otherwise
 * every hook costs one boolean check. Render thread only.
 */
public final class PortalFrameStats implements AutoCloseable {
    private static final PortalFrameStats INSTANCE = new PortalFrameStats();
    private static final int DEBUG_FRAMES = 30;
    private static final Predicate<FrameSnapshot> GPU_MEASURED = frame -> frame.gpuTiming() == GpuTiming.MEASURED;
    private static final Map<FramePhase, String> PHASE_LABELS = new EnumMap<>(Map.ofEntries(Map.entry(FramePhase.SELECT, "select"),
        Map.entry(FramePhase.CULL_ORDER, "cull"), Map.entry(FramePhase.TRANSLUCENT_SORT, "sort"), Map.entry(FramePhase.UNIFORM_PACK, "pack"),
        Map.entry(FramePhase.TARGETS, "targets"), Map.entry(FramePhase.PASS_ENCODE, "encode"), Map.entry(FramePhase.FEATURES, "features"),
        Map.entry(FramePhase.ENVIRONMENT, "env"), Map.entry(FramePhase.BUILDS, "builds"), Map.entry(FramePhase.RESIDENCY, "resident"),
        Map.entry(FramePhase.OTHER, "other")));

    private final FrameCounters counters = new FrameCounters(threadCpuClock());
    private final FrameWindow window = new FrameWindow(DEBUG_FRAMES);
    private final PortalGpuTimer gpu = new PortalGpuTimer();
    private boolean counting;
    private String path = WormholesClientConfig.StreamedViewPath.PER_PROJECTION.key();

    private PortalFrameStats() {
    }

    public static PortalFrameStats instance() {
        return INSTANCE;
    }

    /** Closes the frame counted so far and decides whether the frame now starting is counted. */
    void beginFrame() {
        boolean wasCounting = counting;
        if (wasCounting) {
            finished(counters.finishFrame());
        }
        counting = overlayShown();
        if (counting) {
            if (!wasCounting) {
                window.clear();
            }
            gpu.beginFrame(counters);
        } else {
            gpu.idle();
        }
    }

    boolean counting() {
        return counting;
    }

    void phase(FramePhase phase) {
        if (counting) {
            counters.enter(phase);
        }
    }

    void endPhase(FramePhase phase) {
        if (counting) {
            counters.exit();
        }
    }

    /** The pass itself, or while counting a pass that counts the draws recorded into it. */
    RenderPass counted(RenderPass pass) {
        return counting ? new CountedRenderPass(pass, counters) : pass;
    }

    /** A pass opened for portal rendering. */
    RenderPass opened(RenderPass pass) {
        if (!counting) {
            return pass;
        }
        counters.pass();
        return new CountedRenderPass(pass, counters);
    }

    /** Marks the pass just opened as one that draws a single projection's sky. */
    void skyPass() {
        if (counting) {
            counters.skyPass();
        }
    }

    /** Marks the pass just opened as one that draws a single projection's entities, block entities or clouds. */
    void featurePass() {
        if (counting) {
            counters.featurePass();
        }
    }

    /** {@code uploads} writes of per-frame tables carrying {@code bytes} bytes in all. */
    void uploads(int uploads, long bytes) {
        if (counting) {
            for (int upload = 0; upload < uploads; upload++) {
                counters.upload(upload == 0 ? bytes : 0L);
            }
        }
    }

    /** A destination lightmap update: one pass with one fullscreen triangle. */
    void lightmapUpdated() {
        if (counting) {
            counters.pass();
            counters.draw(3, 1);
        }
    }

    /** A styled view captured into its surface. */
    void capture() {
        if (counting) {
            counters.capture();
        }
    }

    /** An aperture drawn from its style surface instead of its live view. */
    void surfaceDraw() {
        if (counting) {
            counters.surfaceDraw();
        }
    }

    /** A drawn projection; {@code coverage} is null when its selection ran before counting started. */
    void projection(int depth, int sections, ApertureCoverage coverage) {
        if (counting) {
            counters.projection(depth, coverage == null ? 0.0D : coverage.fraction());
            counters.sections(sections);
        }
    }

    void gpuStart() {
        if (counting) {
            gpu.start();
        }
    }

    void gpuMark(GpuSpan span) {
        if (counting) {
            gpu.mark(span);
        }
    }

    void gpuStop() {
        if (counting) {
            gpu.stop();
        }
    }

    /** The finished frame. */
    private void finished(FrameSnapshot frame) {
        window.add(frame);
    }

    /** The detail entry's counter lines, as medians over the last frames, naming the costliest CPU phase. */
    public List<String> debugSections() {
        if (window.size() == 0) {
            return List.of("Optics: counting", pathLine());
        }
        String gpuTime = window.count(GPU_MEASURED) > 0
            ? micros(window.stat(FrameSnapshot::gpuTotalNanos, GPU_MEASURED)) + "us"
            : window.latest().gpuTiming() == GpuTiming.PENDING ? "pending" : "n/a";
        FramePhase costliest = FramePhase.OTHER;
        long costliestMicros = -1L;
        for (FramePhase phase : FramePhase.values()) {
            long micros = micros(window.stat(frame -> frame.cpuNanos(phase)));
            if (micros > costliestMicros) {
                costliest = phase;
                costliestMicros = micros;
            }
        }
        String totals = "Optics: pass=" + median(FrameSnapshot::passes) + " draw=" + median(FrameSnapshot::draws)
            + " view=" + median(FrameSnapshot::projections) + " sect=" + median(FrameSnapshot::sections);
        String time = "Optics cpu=" + micros(window.stat(FrameSnapshot::cpuTotalNanos)) + "us gpu=" + gpuTime + " "
            + PHASE_LABELS.get(costliest) + "=" + costliestMicros + "us";
        if (window.stat(FrameSnapshot::captures).max() > 0L || window.stat(FrameSnapshot::surfaceDraws).max() > 0L) {
            return List.of(totals, time, coverageLine(), pathLine(),
                "Optics style: cap=" + median(FrameSnapshot::captures) + " surf=" + median(FrameSnapshot::surfaceDraws));
        }
        return List.of(totals, time, coverageLine(), pathLine());
    }

    /** Median screen coverage per depth, outermost first. */
    private String coverageLine() {
        int depths = Math.max(1, (int) window.stat(FrameSnapshot::depths).max());
        StringBuilder line = new StringBuilder("Optics cov=");
        for (int depth = 0; depth < depths; depth++) {
            int level = depth;
            double median = window.fractionStat(frame -> frame.coverage(level)).median();
            line.append(depth == 0 ? "" : " ").append(String.format(Locale.ROOT, "%.1f%%", median * 100.0D));
        }
        return line.toString();
    }

    /** Records the streamed view path the frame being prepared draws with. */
    void path(String key) {
        path = key;
    }

    private String pathLine() {
        return "Optics path=" + path;
    }

    private long median(ToLongFunction<FrameSnapshot> counter) {
        return window.stat(counter).median();
    }

    private static long micros(WindowStat stat) {
        return stat.median() / 1000L;
    }

    private static boolean overlayShown() {
        Minecraft minecraft = Minecraft.getInstance();
        return minecraft != null && minecraft.debugEntries.isCurrentlyEnabled(ClientViewDebugEntry.DETAIL_ID);
    }

    private static LongSupplier threadCpuClock() {
        ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        return threads.isCurrentThreadCpuTimeSupported() ? threads::getCurrentThreadCpuTime : () -> 0L;
    }

    @Override
    public void close() {
        gpu.close();
    }
}
