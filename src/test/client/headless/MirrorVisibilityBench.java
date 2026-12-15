import art.arcane.optics.math.Box;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.occlusion.ApertureOcclusion;
import com.sun.management.ThreadMXBean;

import java.lang.management.ManagementFactory;
import java.util.Arrays;

/** CPU-only visibility cost for a moving eye. Excludes Minecraft's chunk lookup and all rendering. */
public final class MirrorVisibilityBench {
    private static final ThreadMXBean METER = (ThreadMXBean) ManagementFactory.getThreadMXBean();
    private static final int EYES = 512;
    private static final int ITERATIONS = 128;
    private static final Box OPENING = new Box(-2, 3, 64, 68, .5, .5);

    private enum SightLine implements ApertureOcclusion.Opaque {
        OPEN, WALL, WINDOW;

        private long reads;

        @Override
        public boolean fullCube(int x, int y, int z) {
            reads++;
            return z == 6 && (this == WALL || this == WINDOW && (x != 0 || y != 65));
        }
    }

    public static void main(String[] args) {
        Vec3d[] eyes = new Vec3d[EYES];
        for (int i = 0; i < eyes.length; i++) {
            double phase = Math.TAU * i / eyes.length;
            eyes[i] = new Vec3d(.5 + Math.sin(phase), 65.62, 13 + Math.cos(phase) * 2);
        }
        for (var line : SightLine.values()) {
            double[] times = new double[9];
            int count = eyes.length * ITERATIONS;
            for (int sample = -5; sample < times.length; sample++) {
                int hidden = 0;
                line.reads = 0;
                long bytes = METER.getCurrentThreadAllocatedBytes();
                long start = System.nanoTime();
                for (int i = 0; i < ITERATIONS; i++) {
                    for (Vec3d eye : eyes) {
                        if (ApertureOcclusion.hidden(eye, OPENING, line)) hidden++;
                    }
                }
                long elapsed = System.nanoTime() - start;
                bytes = METER.getCurrentThreadAllocatedBytes() - bytes;
                if (hidden != (line == SightLine.WALL ? count : 0)) throw new AssertionError(line + " " + hidden);
                if (sample >= 0) times[sample] = (double) elapsed / count;
                if (sample == times.length - 1) {
                    Arrays.sort(times);
                    System.out.printf("%s hidden=%d/%d reads=%.2f median_ns=%.1f bytes=%.2f%n", line, hidden, count,
                        (double) line.reads / count, times[times.length / 2], (double) bytes / count);
                }
            }
        }
    }
}
