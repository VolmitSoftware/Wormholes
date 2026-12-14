package art.arcane.wormholes.modded.client.render.stencil;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.function.ToDoubleFunction;

/** Stable front-to-back ordering with one distance calculation per section and no retained world references. */
final class SectionOrder {
    private static final ThreadLocal<SectionOrder> SCRATCH = ThreadLocal.withInitial(SectionOrder::new);
    private double[] distance = new double[0];
    private int[] offsets = new int[0];
    private int[] order = new int[0];

    private SectionOrder() {
    }

    static <T> void sort(List<T> visible, ToDoubleFunction<T> measure) {
        if (visible.size() > 1) {
            SCRATCH.get().sortSections(visible, measure);
        }
    }

    private <T> void sortSections(List<T> visible, ToDoubleFunction<T> measure) {
        int size = visible.size();
        if (size > distance.length) {
            int capacity = Integer.highestOneBit(size - 1) << 1;
            distance = new double[capacity];
            offsets = new int[capacity];
            order = new int[capacity];
        }
        double min = Double.POSITIVE_INFINITY;
        double max = 0;
        for (int i = 0; i < size; i++) {
            double d = measure.applyAsDouble(visible.get(i));
            distance[i] = d;
            min = Math.min(min, d);
            max = Math.max(max, d);
        }
        if (max == min) {
            return;
        }
        double scale = (size - 1) / (max - min);
        if (!Double.isFinite(scale) || !group(size, min, scale)) {
            visible.sort(Comparator.comparingDouble(measure));
            return;
        }
        // Apply the permutation in place so nested views can reuse the same primitive buffers.
        for (int i = 0; i < size; i++) {
            if (order[i] == i) {
                continue;
            }
            T first = visible.get(i);
            int slot = i;
            while (order[slot] != i) {
                int next = order[slot];
                visible.set(slot, visible.get(next));
                order[slot] = slot;
                slot = next;
            }
            visible.set(slot, first);
            order[slot] = slot;
        }
    }

    private boolean group(int size, double min, double scale) {
        Arrays.fill(offsets, 0, size, 0);
        for (int i = 0; i < size; i++) {
            offsets[(int) ((distance[i] - min) * scale)]++;
        }
        int start = 0;
        for (int i = 0; i < size; i++) {
            int count = offsets[i];
            offsets[i] = start;
            start += count;
        }
        for (int i = 0; i < size; i++) {
            order[offsets[(int) ((distance[i] - min) * scale)]++] = i;
        }

        // Resolve each bucket at full precision. Fall back to the library sort for pathological clusters.
        int moves = size;
        for (int i = 1; i < size; i++) {
            int index = order[i];
            int j = i;
            while (j > 0 && distance[order[j - 1]] > distance[index]) {
                if (--moves < 0) {
                    return false;
                }
                order[j] = order[j - 1];
                j--;
            }
            order[j] = index;
        }
        return true;
    }
}
