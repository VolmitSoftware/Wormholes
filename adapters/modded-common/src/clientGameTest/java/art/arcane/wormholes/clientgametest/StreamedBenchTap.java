package art.arcane.wormholes.clientgametest;

import art.arcane.optics.render.counters.FrameWindow;

import java.util.Map;

/** Streamed projection frame counters exist on the 26.4.1 client only; this target has none to read. */
final class StreamedBenchTap {
    private StreamedBenchTap() {
    }

    static boolean supported() {
        return false;
    }

    static void start(FrameWindow into, int frames, boolean phases) {
        throw new UnsupportedOperationException("streamed projection counters exist on Minecraft 26.4.1 only");
    }

    static boolean recorded() {
        return false;
    }

    static void stop() {
    }

    static Map<String, String> device() {
        return Map.of();
    }

    static String path() {
        throw new UnsupportedOperationException("streamed view paths exist on Minecraft 26.4.1 only");
    }

    static boolean singlePath() {
        return true;
    }

    static void freeze(boolean freeze) {
    }

    static void move(boolean on) {
        throw new UnsupportedOperationException("streamed projection counters exist on Minecraft 26.4.1 only");
    }

    static void pose(double x, double y, double z, float yaw, float pitch, int step) {
        throw new UnsupportedOperationException("streamed projection counters exist on Minecraft 26.4.1 only");
    }

    static final int MOVE_FRAMES = 120;
}
