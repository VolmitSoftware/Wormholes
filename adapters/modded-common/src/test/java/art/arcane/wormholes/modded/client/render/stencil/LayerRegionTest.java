package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.wormholes.modded.client.render.stencil.PortalViewSelection.Window;
import org.junit.Test;

import java.util.Random;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class LayerRegionTest {
    @Test
    public void unknownAndDisjointWindowsUseAllSavedPixelsAndNeverReadThePreviousSibling() {
        LayerRegion root = new LayerRegion(0, 0, 1919, 1079);
        assertEquals(root, root.mark(Window.FULL, 1919, 1079));
        LayerRegion left = root.mark(new Window(-1, -.8, -.6, .12), 1919, 1079);
        LayerRegion right = root.mark(new Window(.6, .4, 1, 1), 1919, 1079);
        assertTrue(left.right() < right.left());
        assertEquals(0, left.left());
        assertEquals(1919, right.right());
        assertEquals(1079, right.top());
        assertSame(left, left.mark(null, 1919, 1079));
        assertSame(left, left.mark(new Window(.6, .4, 1, 1), 1919, 1079));
        assertSame(left, left.mark(new Window(Double.NaN, 0, 1, 1), 1919, 1079));
        assertSame(left, left.mark(new Window(-1, 0, -1, 1), 1919, 1079));
        assertEquals(left, left.mark(Window.FULL, 1919, 1079));
    }

    @Test
    public void aWindowIsSurroundedByOnePixelInsideTheTarget() {
        assertEquals(new LayerRegion(0, 0, 200, 100), LayerRegion.around(Window.FULL, 200, 100));
        assertEquals(new LayerRegion(49, 24, 151, 76), LayerRegion.around(new Window(-0.5D, -0.5D, 0.5D, 0.5D), 200, 100));
        assertEquals(new LayerRegion(99, 0, 114, 11), LayerRegion.around(new Window(0.005D, -1.0D, 0.125D, -0.81D), 200, 100));
    }

    @Test
    public void nestedWindowsRetainJitteredSamplesOnAllEdges() {
        Random random = new Random(4291);
        for (int i = 0; i < 2048; i++) {
            int w = 1 + random.nextInt(8192), h = 1 + random.nextInt(4096);
            LayerRegion parent = new LayerRegion(0, 0, w, h);
            Window window = Window.FULL;
            for (int depth = 0; depth < 8; depth++) {
                double x = window.minX(), y = window.minY();
                double dx = (window.maxX() - x) * .49, dy = (window.maxY() - y) * .49;
                window = new Window(x + dx * random.nextDouble(), y + dy * random.nextDouble(),
                    window.maxX() - dx * random.nextDouble(), window.maxY() - dy * random.nextDouble());
                LayerRegion r = parent.mark(window, w, h);
                assertTrue(r.width() > 0 && r.height() > 0);
                assertTrue(parent.left() <= r.left() && parent.bottom() <= r.bottom());
                assertTrue(parent.right() >= r.right() && parent.top() >= r.top());
                assertTrue(r.left() <= Math.max(0, (window.minX() + .99) * w * .5));
                assertTrue(r.bottom() <= Math.max(0, (window.minY() + .99) * h * .5));
                assertTrue(r.right() >= Math.min(w, (window.maxX() + 1.01) * w * .5));
                assertTrue(r.top() >= Math.min(h, (window.maxY() + 1.01) * h * .5));
                assertSame(r, r.sampled(w, h, w, h));
                parent = r;
            }
        }
    }

    @Test
    public void oddAndScaledTargetsCoverBothBilinearTapsEvenForOnePixelMarks() {
        for (int w : new int[]{1, 2, 13, 63, 257, 1921, 4095}) {
            for (int width : new int[]{1, 7, 16, 97, 1024, 1441, 4096}) {
                for (int x = 0; x < w; x++) {
                    LayerRegion r = new LayerRegion(x, x, x + 1, x + 1).sampled(w, w, width, width);
                    double position = (x + .5) * width / w - .5;
                    assertTrue(r.left() >= 0 && r.right() <= width);
                    assertEquals(r.left(), r.bottom());
                    assertEquals(r.right(), r.top());
                    assertTrue(r.left() <= Math.max(0, Math.floor(position)));
                    assertTrue(r.right() > Math.min(width - 1, Math.ceil(position)));
                }
            }
        }
    }
}
