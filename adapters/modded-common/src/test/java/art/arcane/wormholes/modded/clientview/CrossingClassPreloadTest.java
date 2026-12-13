package art.arcane.wormholes.modded.clientview;

import org.junit.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.assertTrue;

public class CrossingClassPreloadTest {
    @Test
    public void everyPreloadedCrossingClassExists() {
        CrossingClassPreload.load(CrossingClassPreloadTest.class.getClassLoader());
    }

    @Test
    public void preloadListsEachClassOnce() {
        Set<String> seen = new HashSet<>();
        for (String name : CrossingClassPreload.CLASSES) {
            assertTrue("listed twice: " + name, seen.add(name));
        }
    }
}
