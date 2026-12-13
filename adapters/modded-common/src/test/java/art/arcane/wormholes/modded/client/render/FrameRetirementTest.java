package art.arcane.wormholes.modded.client.render;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class FrameRetirementTest {
    @Test
    public void retiredResourceStaysOpenThroughTheNextFrameAndClosesOnTheSecond() {
        FrameRetirement<Resource> retirement = new FrameRetirement<>();
        List<String> closed = new ArrayList<>();
        retirement.retire(new Resource("a", closed), 10L);
        retirement.closeBefore(10L);
        retirement.closeBefore(11L);
        assertTrue(closed.isEmpty());
        retirement.retire(new Resource("b", closed), 11L);
        retirement.closeBefore(12L);
        assertEquals(List.of("a"), closed);
        assertEquals(1, retirement.size());
        retirement.closeBefore(13L);
        assertEquals(List.of("a", "b"), closed);
    }

    @Test
    public void closeAllClosesEverythingInRetirementOrder() {
        FrameRetirement<Resource> retirement = new FrameRetirement<>();
        List<String> closed = new ArrayList<>();
        retirement.retire(new Resource("a", closed), 5L);
        retirement.retire(new Resource("b", closed), 6L);
        retirement.closeAll();
        assertEquals(List.of("a", "b"), closed);
        assertEquals(0, retirement.size());
    }

    private record Resource(String name, List<String> closed) implements AutoCloseable {
        @Override
        public void close() {
            closed.add(name);
        }
    }
}
