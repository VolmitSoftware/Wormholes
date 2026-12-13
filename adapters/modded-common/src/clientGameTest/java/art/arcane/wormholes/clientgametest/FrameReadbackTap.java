package art.arcane.wormholes.clientgametest;

import art.arcane.wormholes.modded.client.ClientRenderAccess;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.function.IntUnaryOperator;

/**
 * Reads back the main framebuffer at the end of every rendered frame and sorts the pixels at the points a {@link Probe}
 * places for that frame into classes. Frames whose readback cannot be issued because too many are still in flight are
 * counted as skipped. Render thread only.
 */
public final class FrameReadbackTap {
    private static final int CAPACITY = 6;
    /** Unsaved frames kept back so a saved frame can bring the ones rendered just before it. */
    private static final int PRECEDING = 2;
    private static final List<Result> RESULTS = new ArrayList<>(4096);
    private static final Deque<Held> HELD = new ArrayDeque<>(PRECEDING + 1);
    private static Probe probe;
    private static IntUnaryOperator classifier;
    private static int classes;
    private static boolean active;
    private static int frame;
    private static int outstanding;
    private static int skipped;
    private static String phase = "-";
    private static Path images;
    private static Saver saver;
    private static int saved;
    private static int saveLimit;

    private FrameReadbackTap() {
    }

    public interface Probe {
        Plan plan(Minecraft minecraft);
    }

    public interface Saver {
        boolean save(Result result);

        /** Whether a frame this saver keeps also brings the frames rendered just before it. */
        default boolean withPreceding(Result result) {
            return false;
        }
    }

    private record Held(int index, String label, String mode, NativeImage image) {
    }

    public record Plan(String mode, int[] xs, int[] ys, int[] groups, int groupCount, String detail) {
    }

    public record Result(int frame, String phase, String mode, String detail, int[][] counts, long issuedNanos, String image) {
        public int total(int group) {
            int total = 0;
            for (int count : counts[group]) {
                total += count;
            }
            return total;
        }

        public int count(int group, int type) {
            return counts[group][type];
        }

        public double fraction(int group, int type) {
            int total = total(group);
            return total == 0 ? 0.0D : counts[group][type] / (double) total;
        }
    }

    static synchronized void start(Probe frameProbe, IntUnaryOperator pixelClasses, int classCount, Path imageDirectory, Saver imageSaver, int imageLimit) {
        RESULTS.clear();
        releaseHeld();
        probe = frameProbe;
        classifier = pixelClasses;
        classes = classCount;
        frame = 0;
        skipped = 0;
        phase = "-";
        images = imageDirectory;
        saver = imageSaver;
        saved = 0;
        saveLimit = imageLimit;
        active = true;
    }

    static synchronized void phase(String name) {
        phase = name;
    }

    static synchronized void stop() {
        active = false;
        if (outstanding == 0) {
            releaseHeld();
        }
    }

    private static void releaseHeld() {
        for (Held held : HELD) {
            held.image().close();
        }
        HELD.clear();
    }

    static synchronized boolean drained() {
        return outstanding == 0;
    }

    static synchronized List<Result> results() {
        List<Result> sorted = new ArrayList<>(RESULTS);
        sorted.sort((first, second) -> Integer.compare(first.frame(), second.frame()));
        return sorted;
    }

    static synchronized int skipped() {
        return skipped;
    }

    public static synchronized void frameEnded() {
        if (!active) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        int index = frame++;
        if (outstanding >= CAPACITY) {
            skipped++;
            return;
        }
        Plan plan = probe.plan(minecraft);
        if (plan == null) {
            return;
        }
        String label = phase;
        long issued = System.nanoTime();
        outstanding++;
        Screenshot.takeScreenshot(ClientRenderAccess.mainTarget(minecraft), image -> completed(index, label, plan, issued, image));
    }

    private static void completed(int index, String label, Plan plan, long issued, NativeImage image) {
        boolean kept = false;
        try {
            int[][] counts = new int[plan.groupCount()][classes];
            for (int point = 0; point < plan.xs().length; point++) {
                int x = plan.xs()[point];
                int y = plan.ys()[point];
                if (x < 0 || y < 0 || x >= image.getWidth() || y >= image.getHeight()) {
                    continue;
                }
                counts[plan.groups()[point]][classifier.applyAsInt(image.getPixel(x, y))]++;
            }
            Result result = new Result(index, label, plan.mode(), plan.detail(), counts, issued, null);
            synchronized (FrameReadbackTap.class) {
                if (images != null && saver != null && saved < saveLimit && saver.save(result)) {
                    if (saver.withPreceding(result)) {
                        for (Held held : HELD) {
                            write(held.index(), held.label(), held.mode(), held.image());
                        }
                    }
                    releaseHeld();
                    result = new Result(index, label, plan.mode(), plan.detail(), counts, issued, write(index, label, plan.mode(), image));
                } else if (images != null && saver != null && active) {
                    HELD.addLast(new Held(index, label, plan.mode(), image));
                    kept = true;
                    if (HELD.size() > PRECEDING) {
                        HELD.removeFirst().image().close();
                    }
                }
                RESULTS.add(result);
            }
        } finally {
            if (!kept) {
                image.close();
            }
            synchronized (FrameReadbackTap.class) {
                outstanding--;
                if (!active && outstanding == 0) {
                    releaseHeld();
                }
            }
        }
    }

    private static String write(int index, String label, String mode, NativeImage image) {
        Path file = images.resolve(String.format("frame-%05d-%s-%s.png", index, label, mode));
        try {
            Files.createDirectories(images);
            image.writeToFile(file);
            saved++;
            return file.toString();
        } catch (IOException failure) {
            return "unwritten: " + failure;
        }
    }
}
