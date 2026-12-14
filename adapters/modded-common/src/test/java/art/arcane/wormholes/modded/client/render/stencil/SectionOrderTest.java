package art.arcane.wormholes.modded.client.render.stencil;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;

import static org.junit.Assert.assertEquals;

public class SectionOrderTest {
    private record Entry(int id, double distance) {
    }

    @Test
    public void matchesStableSortAfterGrowthShrinkAndChangesOfCamera() {
        Random random = new Random(91234);
        for (int size : new int[] {0, 1, 2, 16, 17, 513, 16385, 7, 4096, 0, 19}) {
            List<Entry> sections = new ObjectArrayList<>();
            for (int i = 0; i < size; i++) {
                double distance = random.nextInt(100);
                sections.add(new Entry(i, i % 3 == 0 ? Math.nextUp(distance) : distance));
            }
            check(sections);
        }
    }

    @Test
    public void preservesTiesAndHandlesDenseClustersWithOneDistantSection() {
        List<Entry> sections = new ArrayList<>();
        for (int i = 0; i < 2048; i++) {
            sections.add(new Entry(i, (2048 - i) / 2));
        }
        sections.add(new Entry(2048, 1.0E15));
        check(sections);
        sections.replaceAll(entry -> new Entry(entry.id(), 1.0));
        check(sections);
    }

    @Test
    public void nonFiniteDistancesUseComparatorOrdering() {
        check(new ArrayList<>(List.of(new Entry(0, Double.NaN), new Entry(1, Double.POSITIVE_INFINITY), new Entry(2, 0))));
    }

    private static void check(List<Entry> sections) {
        List<Entry> expected = new ArrayList<>(sections);
        expected.sort(Comparator.comparingDouble(Entry::distance));
        SectionOrder.sort(sections, Entry::distance);
        assertEquals(expected, sections);
    }
}
