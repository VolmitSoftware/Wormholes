package art.arcane.wormholes.clientgametest;

import art.arcane.optics.render.counters.FrameSnapshot;
import com.google.gson.JsonObject;

import java.util.List;
import java.util.Set;

/** Metal Shaders runs on the 26.4.1 client only; this target has no compiles or GPU timeline to read. */
final class MetalBenchTap {
    private MetalBenchTap() {
    }

    static boolean installed() {
        return false;
    }

    static boolean shaded() {
        return false;
    }

    static Mark mark() {
        return new Mark();
    }

    static void record(boolean on) {
    }

    static List<Long> frameCpu() {
        return List.of();
    }

    static List<FrameSnapshot> frames() {
        return List.of();
    }

    static List<Long> projectionTicks() {
        return List.of();
    }

    static List<Long> viewTicks() {
        return List.of();
    }

    static long failedCompiles(Mark from, Mark to) {
        return 0L;
    }

    static long renderCompiles(Mark from, Mark to) {
        return 0L;
    }

    static Set<String> failedVariants() {
        return Set.of();
    }

    static JsonObject window(Mark from, Mark to, long frames) {
        return new JsonObject();
    }

    record Mark() {
    }
}
