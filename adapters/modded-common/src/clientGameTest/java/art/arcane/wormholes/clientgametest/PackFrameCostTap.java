package art.arcane.wormholes.clientgametest;

import java.util.List;

/** Extra shader pack frames per game frame for measuring what a pack frame per portal view costs. Minecraft 26.4.1 only. */
public final class PackFrameCostTap {
    private PackFrameCostTap() {
    }

    static boolean supported() {
        return false;
    }

    static void configure(int count, boolean shared, float rect, boolean prepare) {
        throw new UnsupportedOperationException("pack frame cost exists on Minecraft 26.4.1 only");
    }

    static int drawn() {
        throw new UnsupportedOperationException("pack frame cost exists on Minecraft 26.4.1 only");
    }

    static void recording(boolean on) {
        throw new UnsupportedOperationException("pack frame cost exists on Minecraft 26.4.1 only");
    }

    static List<long[]> frames() {
        throw new UnsupportedOperationException("pack frame cost exists on Minecraft 26.4.1 only");
    }

    static List<long[]> gpu() {
        throw new UnsupportedOperationException("pack frame cost exists on Minecraft 26.4.1 only");
    }

    static String failure() {
        throw new UnsupportedOperationException("pack frame cost exists on Minecraft 26.4.1 only");
    }

    static String memory() {
        throw new UnsupportedOperationException("pack frame cost exists on Minecraft 26.4.1 only");
    }

    static String passes() {
        throw new UnsupportedOperationException("pack frame cost exists on Minecraft 26.4.1 only");
    }

    static String pipelines() {
        throw new UnsupportedOperationException("pack frame cost exists on Minecraft 26.4.1 only");
    }
}
