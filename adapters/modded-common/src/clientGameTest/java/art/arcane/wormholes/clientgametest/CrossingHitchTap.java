package art.arcane.wormholes.clientgametest;

import art.arcane.wormholes.modded.client.ClientMeshSections;
import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.client.render.WormholesRenderers;
import com.sun.management.GarbageCollectionNotificationInfo;
import net.minecraft.client.Minecraft;

import javax.management.Notification;
import javax.management.NotificationEmitter;
import javax.management.NotificationListener;
import javax.management.openmbean.CompositeData;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Per-frame render-thread CPU time with the frame limiter excluded, GPU time of the whole frame where the device can
 * time it, and the integrated server's thread CPU and tick time around each frame, with the frame split into the
 * client tick, the level extraction, the game render, the level render, client light updates and the portal renderer's
 * phases. GC pauses are matched to frames by wall time. With Sodium each recorded frame also counts the screen samples
 * that show a never-built section, after the frame's CPU time is taken, and the pipelines the device compiled in it. Frame hooks run on the render thread; server hooks on
 * the server thread.
 */
public final class CrossingHitchTap {
    private static final int CAPACITY = 32_768;
    private static final ThreadMXBean THREADS = ManagementFactory.getThreadMXBean();
    private static final boolean SODIUM = WormholesRenderers.installed(WormholesRenderers.SODIUM);
    private static final Field MESH_REVISION = meshRevisionField();
    private static final long JVM_START_MILLIS = ManagementFactory.getRuntimeMXBean().getStartTime();
    private static final ConcurrentLinkedQueue<long[]> SERVER_TICKS = new ConcurrentLinkedQueue<>();
    private static final ConcurrentLinkedQueue<long[]> PAUSES = new ConcurrentLinkedQueue<>();
    private static final List<Frame> FRAMES = new ArrayList<>(CAPACITY);
    private static final long[] GPU = new long[CAPACITY];
    private static final long[] PORTAL_CPU = new long[CAPACITY];
    private static final long[] PORTAL_BUILDS = new long[CAPACITY];
    private static final long[] PORTAL_RESIDENCY = new long[CAPACITY];
    private static final long[] PORTAL_GPU = new long[CAPACITY];
    private static volatile boolean active;
    private static volatile boolean recording;
    private static volatile long serverThread = -1L;
    private static boolean listening;
    private static boolean portalCounting;
    private static String phase = "-";
    private static long frameCpu;
    private static long frameWall;
    private static long frameEpoch;
    private static long limiterCpu;
    private static long limiterStarted;
    private static long tickStarted;
    private static long tickCpu;
    private static int extractDepth;
    private static long extractStarted;
    private static long extractCpu;
    private static long renderStarted;
    private static long renderCpu;
    private static long levelStarted;
    private static long levelCpu;
    private static int lightDepth;
    private static long lightStarted;
    private static long lightCpu;
    private static int lightUpdates;
    private static int localFirstBuilds;
    private static int localStreamedBuilds;
    private static int revisionAtStart;
    private static int swapRevision;
    private static long serverCpuAtStart;
    private static int levelAtStart;
    private static int lastLevel;
    private static int chunksAtStart;
    private static long compilesAtStart;
    private static long serverTickStarted;
    private static long serverTickWall;

    private CrossingHitchTap() {
    }

    public record Frame(int index, String phase, long cpuNanos, long tickNanos, long extractNanos, long renderNanos, long levelNanos, long lightNanos, int lightUpdates,
                        long serverCpuNanos, long serverTickMaxNanos, long serverTickWallMaxNanos, int serverTicks, long gcPauseMillis,
                        boolean levelSwapped, int chunkDelta, int holes, int compiles, int localFirstBuilds, int localStreamedBuilds, long epochMillis, long wallNanos) {
    }

    public record Measured(Frame frame, long gpuNanos, long portalCpuNanos, long portalBuildNanos, long portalResidencyNanos, long portalGpuNanos) {
        String line() {
            return String.format(Locale.ROOT,
                "frame=%d phase=%s cpuMs=%.2f gpuMs=%s tickMs=%.2f extractMs=%.2f renderMs=%.2f levelMs=%.2f lightMs=%.2f lightUpdates=%d portalCpuMs=%.2f"
                    + " portalBuildsMs=%.2f portalResidencyMs=%.2f portalGpuMs=%s serverCpuMs=%.2f serverTickMaxMs=%.2f serverTickWallMaxMs=%.2f"
                    + " serverTicks=%d gcPauseMs=%d levelSwap=%s chunkDelta=%d holes=%d compiles=%d localFirstBuilds=%d localStreamedBuilds=%d epochMs=%d spanMs=%d",
                frame.index(), frame.phase(), frame.cpuNanos() / 1.0E6D, gpuNanos < 0L ? "n/a" : String.format(Locale.ROOT, "%.2f", gpuNanos / 1.0E6D),
                frame.tickNanos() / 1.0E6D, frame.extractNanos() / 1.0E6D, frame.renderNanos() / 1.0E6D, frame.levelNanos() / 1.0E6D,
                frame.lightNanos() / 1.0E6D, frame.lightUpdates(),
                portalCpuNanos / 1.0E6D, portalBuildNanos / 1.0E6D, portalResidencyNanos / 1.0E6D,
                portalGpuNanos < 0L ? "n/a" : String.format(Locale.ROOT, "%.2f", portalGpuNanos / 1.0E6D), frame.serverCpuNanos() / 1.0E6D,
                frame.serverTickMaxNanos() / 1.0E6D, frame.serverTickWallMaxNanos() / 1.0E6D, frame.serverTicks(), frame.gcPauseMillis(), frame.levelSwapped(),
                frame.chunkDelta(), frame.holes(), frame.compiles(), frame.localFirstBuilds(), frame.localStreamedBuilds(), frame.epochMillis(), frame.wallNanos() / 1_000_000L);
        }
    }

    static synchronized void start(boolean countPortals) {
        listen();
        FRAMES.clear();
        Arrays.fill(GPU, -1L);
        Arrays.fill(PORTAL_CPU, 0L);
        Arrays.fill(PORTAL_BUILDS, 0L);
        Arrays.fill(PORTAL_RESIDENCY, 0L);
        Arrays.fill(PORTAL_GPU, -1L);
        SERVER_TICKS.clear();
        PAUSES.clear();
        portalCounting = countPortals;
        extractDepth = 0;
        phase = "-";
        lastLevel = 0;
        active = true;
        PipelineCompiles.record();
        FrameGpuClock.start();
    }

    static synchronized void phase(String name) {
        phase = name;
    }

    static synchronized void recording(boolean on) {
        recording = on;
    }

    static synchronized int frames() {
        return FRAMES.size();
    }

    static synchronized List<Measured> stop() {
        active = false;
        recording = false;
        FrameGpuClock.stop();
        List<Measured> measured = new ArrayList<>(FRAMES.size());
        for (Frame frame : FRAMES) {
            int index = frame.index();
            measured.add(new Measured(frame, GPU[index], PORTAL_CPU[index], PORTAL_BUILDS[index], PORTAL_RESIDENCY[index], PORTAL_GPU[index]));
        }
        return measured;
    }

    public static boolean portalCounting() {
        return active && portalCounting;
    }

    public static void portalFrame(long cpuNanos, long buildNanos, long residencyNanos, long gpuNanos) {
        if (!active || !recording) {
            return;
        }
        int index = FRAMES.size() - 1;
        if (index >= 0 && index < CAPACITY) {
            PORTAL_CPU[index] = cpuNanos;
            PORTAL_BUILDS[index] = buildNanos;
            PORTAL_RESIDENCY[index] = residencyNanos;
            PORTAL_GPU[index] = gpuNanos;
        }
    }

    static void gpuResult(int index, long nanos) {
        if (index >= 0 && index < CAPACITY) {
            GPU[index] = nanos;
        }
    }

    public static void frameStarted() {
        if (!active) {
            return;
        }
        frameCpu = THREADS.getCurrentThreadCpuTime();
        frameWall = System.nanoTime();
        frameEpoch = System.currentTimeMillis();
        limiterCpu = 0L;
        tickCpu = 0L;
        extractCpu = 0L;
        renderCpu = 0L;
        levelCpu = 0L;
        lightCpu = 0L;
        lightUpdates = 0;
        localFirstBuilds = 0;
        localStreamedBuilds = 0;
        revisionAtStart = meshRevision();
        long server = serverThread;
        serverCpuAtStart = server < 0L ? -1L : THREADS.getThreadCpuTime(server);
        Minecraft minecraft = Minecraft.getInstance();
        levelAtStart = minecraft.level == null ? 0 : System.identityHashCode(minecraft.level);
        chunksAtStart = minecraft.level == null ? 0 : minecraft.level.getChunkSource().getLoadedChunksCount();
        compilesAtStart = PipelineCompiles.count();
        if (recording) {
            FrameGpuClock.frameStarted(FRAMES.size());
        }
    }

    public static void frameEnded() {
        if (!active || frameCpu == 0L) {
            return;
        }
        long cpu = THREADS.getCurrentThreadCpuTime() - frameCpu - limiterCpu;
        long wall = System.nanoTime() - frameWall;
        frameCpu = 0L;
        FrameGpuClock.frameEnded(recording);
        FrameGpuClock.poll();
        Minecraft minecraft = Minecraft.getInstance();
        int level = minecraft.level == null ? 0 : System.identityHashCode(minecraft.level);
        boolean swapped = level != levelAtStart || lastLevel != 0 && level != lastLevel;
        if (swapped) {
            swapRevision = revisionAtStart;
        }
        lastLevel = level;
        int chunks = minecraft.level == null ? 0 : minecraft.level.getChunkSource().getLoadedChunksCount();
        long server = serverThread;
        long serverCpu = server < 0L || serverCpuAtStart < 0L ? 0L : Math.max(0L, THREADS.getThreadCpuTime(server) - serverCpuAtStart);
        long now = System.nanoTime();
        long tickMax = 0L;
        long tickWallMax = 0L;
        int ticks = 0;
        for (long[] tick = SERVER_TICKS.peek(); tick != null && tick[0] <= now; tick = SERVER_TICKS.peek()) {
            SERVER_TICKS.poll();
            tickMax = Math.max(tickMax, tick[1]);
            tickWallMax = Math.max(tickWallMax, tick[2]);
            ticks++;
        }
        long frameEnd = frameEpoch + wall / 1_000_000L;
        long paused = 0L;
        for (long[] pause : PAUSES) {
            long overlap = Math.min(frameEnd, pause[0] + pause[1]) - Math.max(frameEpoch, pause[0]);
            if (overlap > 0L) {
                paused += overlap;
            }
        }
        if (!recording) {
            return;
        }
        int holes = SODIUM ? ArrivalSectionProbe.holes(minecraft) : -1;
        synchronized (CrossingHitchTap.class) {
            if (FRAMES.size() < CAPACITY) {
                FRAMES.add(new Frame(FRAMES.size(), phase, cpu, tickCpu, extractCpu, renderCpu, levelCpu, lightCpu, lightUpdates, serverCpu, tickMax, tickWallMax, ticks,
                    paused, swapped, chunks - chunksAtStart, holes, (int) (PipelineCompiles.count() - compilesAtStart), localFirstBuilds, localStreamedBuilds, frameEpoch, wall));
            }
        }
    }

    /**
     * A section mesh compiled for the first time for a view rooted in the current level; render thread. Counted apart
     * when the view received the section only after the last level swap began.
     */
    public static void localFirstBuild(long sectionRevision) {
        if (!active) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        int level = minecraft.level == null ? 0 : System.identityHashCode(minecraft.level);
        int swap = level != levelAtStart ? revisionAtStart : swapRevision;
        if (sectionRevision > swap) {
            localStreamedBuilds++;
        } else {
            localFirstBuilds++;
        }
    }

    /** The view stream's section revision counter: every section received so far holds a revision at or below it. */
    private static int meshRevision() {
        WormholesClient client = WormholesClient.instance();
        if (client == null || MESH_REVISION == null) {
            return 0;
        }
        try {
            return ((AtomicInteger) MESH_REVISION.get(client.session().meshes())).get();
        } catch (IllegalAccessException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static Field meshRevisionField() {
        try {
            Field field = ClientMeshSections.class.getDeclaredField("revision");
            field.setAccessible(true);
            return field;
        } catch (NoSuchFieldException failure) {
            throw new IllegalStateException(failure);
        }
    }

    public static void limiterStarted() {
        if (active) {
            limiterStarted = THREADS.getCurrentThreadCpuTime();
        }
    }

    public static void limiterEnded() {
        if (active && limiterStarted != 0L) {
            limiterCpu += THREADS.getCurrentThreadCpuTime() - limiterStarted;
            limiterStarted = 0L;
        }
    }

    public static void tickStarted() {
        if (active) {
            tickStarted = THREADS.getCurrentThreadCpuTime();
        }
    }

    public static void tickEnded() {
        if (active && tickStarted != 0L) {
            tickCpu += THREADS.getCurrentThreadCpuTime() - tickStarted;
            tickStarted = 0L;
        }
    }

    public static void extractStarted() {
        if (active && extractDepth++ == 0) {
            extractStarted = THREADS.getCurrentThreadCpuTime();
        }
    }

    public static void extractEnded() {
        if (active && extractDepth > 0 && --extractDepth == 0) {
            extractCpu += THREADS.getCurrentThreadCpuTime() - extractStarted;
        }
    }

    public static void renderStarted() {
        if (active) {
            renderStarted = THREADS.getCurrentThreadCpuTime();
        }
    }

    public static void renderEnded() {
        if (active && renderStarted != 0L) {
            renderCpu += THREADS.getCurrentThreadCpuTime() - renderStarted;
            renderStarted = 0L;
        }
    }

    public static void levelStarted() {
        if (active) {
            levelStarted = THREADS.getCurrentThreadCpuTime();
        }
    }

    public static void levelEnded() {
        if (active && levelStarted != 0L) {
            levelCpu += THREADS.getCurrentThreadCpuTime() - levelStarted;
            levelStarted = 0L;
        }
    }

    public static void lightStarted() {
        if (active && Minecraft.getInstance().isSameThread() && lightDepth++ == 0) {
            lightStarted = THREADS.getCurrentThreadCpuTime();
        }
    }

    public static void lightEnded(int updates) {
        if (active && Minecraft.getInstance().isSameThread() && lightDepth > 0 && --lightDepth == 0) {
            lightCpu += THREADS.getCurrentThreadCpuTime() - lightStarted;
            lightUpdates += updates;
        }
    }

    public static void serverTickStarted() {
        if (active) {
            serverThread = Thread.currentThread().threadId();
            serverTickStarted = THREADS.getCurrentThreadCpuTime();
            serverTickWall = System.nanoTime();
        }
    }

    public static void serverTickEnded() {
        if (active && serverTickStarted != 0L) {
            SERVER_TICKS.add(new long[] {System.nanoTime(), THREADS.getCurrentThreadCpuTime() - serverTickStarted, System.nanoTime() - serverTickWall});
            serverTickStarted = 0L;
        }
    }

    static List<Measured> worst(List<Measured> frames, int count, Comparator<Measured> order) {
        List<Measured> sorted = new ArrayList<>(frames);
        sorted.sort(order.reversed());
        return sorted.subList(0, Math.min(count, sorted.size()));
    }

    private static void listen() {
        if (listening) {
            return;
        }
        listening = true;
        NotificationListener listener = (Notification notification, Object handback) -> {
            if (!GarbageCollectionNotificationInfo.GARBAGE_COLLECTION_NOTIFICATION.equals(notification.getType())) {
                return;
            }
            GarbageCollectionNotificationInfo info = GarbageCollectionNotificationInfo.from((CompositeData) notification.getUserData());
            if (info.getGcName().contains("Concurrent") || info.getGcName().contains("Cycles")) {
                return;
            }
            PAUSES.add(new long[] {JVM_START_MILLIS + info.getGcInfo().getStartTime(), info.getGcInfo().getDuration()});
        };
        for (GarbageCollectorMXBean collector : ManagementFactory.getGarbageCollectorMXBeans()) {
            if (collector instanceof NotificationEmitter emitter) {
                emitter.addNotificationListener(listener, null, null);
            }
        }
    }
}
