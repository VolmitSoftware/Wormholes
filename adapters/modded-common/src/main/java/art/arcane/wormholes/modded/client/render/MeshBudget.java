package art.arcane.wormholes.modded.client.render;

import it.unimi.dsi.fastutil.ints.IntArrays;

/**
 * Which resident view sections leave when their meshes outgrow the GPU budget, and which evicted sections may be built
 * again after the camera moves. Sections are kept nearest first; a section farther than every resident one is not built
 * while the budget is nearly full, since it would be the first evicted.
 */
final class MeshBudget {
    private static final int FULL_EIGHTHS = 7;

    private MeshBudget() {
    }

    /** The indices to evict, farthest first, until {@code total} minus their bytes fits {@code budget}. */
    static int[] evictions(double[] distances, long[] bytes, long total, long budget) {
        if (total <= budget) {
            return new int[0];
        }
        int[] order = new int[distances.length];
        for (int index = 0; index < order.length; index++) {
            order[index] = index;
        }
        IntArrays.quickSort(order, (left, right) -> Double.compare(distances[right], distances[left]));
        long remaining = total;
        int count = 0;
        while (count < order.length && remaining > budget) {
            remaining -= bytes[order[count]];
            count++;
        }
        int[] evicted = new int[count];
        System.arraycopy(order, 0, evicted, 0, count);
        return evicted;
    }

    /** Evicted sections nearer than this may be built again. */
    static double readmitHorizon(double farthestResident, long total, long budget) {
        return total >= budget / 8L * FULL_EIGHTHS ? farthestResident : Double.POSITIVE_INFINITY;
    }

    /**
     * This frame's trim, or null when nothing is over. A refusal is a ceiling the device enforced: resident sections go,
     * farthest first, while the meshes hold more than it and on the frame it happened, which makes room for the refused
     * section's next build. The device allocator's report is only its estimate: over it, retained meshes go and no
     * resident section does.
     *
     * @param meshBytes   bytes the view meshes hold
     * @param ceiling     the mesh bytes held when the device refused an allocation; 0 while no refusal holds
     * @param refusedNow  whether the device refused an allocation since the last trim
     */
    static Trim trim(long meshBytes, long ceiling, boolean refusedNow, long deviceUsage, long deviceBudget) {
        if (ceiling > 0L && (refusedNow || meshBytes > ceiling)) {
            return new Trim(meshBytes, ceiling / 8L * FULL_EIGHTHS, true);
        }
        if (deviceBudget > 0L && deviceUsage > deviceBudget) {
            return new Trim(deviceUsage, deviceBudget / 8L * FULL_EIGHTHS, false);
        }
        return null;
    }

    /**
     * The refusal ceiling once the meshes hold {@code meshBytes}: released, as 0, when they hold less than the last trim
     * under it left, which only something other than the trim frees: a closed view, sections unloaded or out of interest,
     * retained meshes drained, a cleared renderer. Mesh bytes freed and rebuilt in between are not a release.
     *
     * @param trimmed the mesh bytes the last trim under this ceiling left; 0 while none ran since the refusal
     */
    static long ceiling(long meshBytes, long ceiling, long trimmed) {
        return ceiling > 0L && meshBytes < trimmed ? 0L : ceiling;
    }

    /** Use brought down to {@code target}; resident sections may go only when {@code residents}. */
    record Trim(long usage, long target, boolean residents) {
    }
}
