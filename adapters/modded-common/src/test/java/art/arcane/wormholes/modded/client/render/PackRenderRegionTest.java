package art.arcane.wormholes.modded.client.render;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class PackRenderRegionTest {
    private static final double QUAD = 0.5D;

    @Test
    public void unscaledPackIsTheIdentity() {
        assertSame(PackRenderRegion.IDENTITY, measure(1920, 1080, 1.0D, 1.0D, Anchor.LOWER_LEFT));
        assertTrue(measure(1920, 1080, 1.0D, 1.0D, Anchor.LOWER_LEFT).identity());
    }

    @Test
    public void pixelRoundingOfAnUnscaledPackStaysTheIdentity() {
        assertSame(PackRenderRegion.IDENTITY, measure(1919, 1079, 1.0D, 1.0D, Anchor.LOWER_LEFT));
        double[] expected = expected(1919, 1079);
        int[] jittered = {cover(expected[0] + 0.6D), cover(expected[1] - 0.6D), cover(expected[2] + 0.6D) - 1, cover(expected[3] - 0.6D) - 1};
        assertSame(PackRenderRegion.IDENTITY, PackRenderRegion.fit(1919, 1079, expected, jittered));
    }

    @Test
    public void lowerLeftUpscalingMapsEveryPixelIntoItsScaledRegion() {
        for (double scale : new double[]{0.75D, 0.5D, 0.33D, 0.9D}) {
            PackRenderRegion region = measure(1920, 1080, scale, scale, Anchor.LOWER_LEFT);
            assertMaps(region, 1920, 1080, scale, scale, Anchor.LOWER_LEFT);
        }
    }

    @Test
    public void nonSquareScalesAreFittedPerAxis() {
        PackRenderRegion region = measure(2560, 1440, 0.75D, 0.5D, Anchor.LOWER_LEFT);
        assertMaps(region, 2560, 1440, 0.75D, 0.5D, Anchor.LOWER_LEFT);
    }

    @Test
    public void centredRegionsCarryTheirOffset() {
        PackRenderRegion region = measure(1280, 720, 0.6D, 0.6D, Anchor.CENTRE);
        assertMaps(region, 1280, 720, 0.6D, 0.6D, Anchor.CENTRE);
    }

    @Test
    public void rectanglesWithoutAreaAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> PackRenderRegion.fit(100, 100, expected(100, 100), new int[]{40, 40, 30, 60}));
        assertThrows(IllegalArgumentException.class, () -> PackRenderRegion.fit(0, 100, expected(100, 100), new int[]{25, 25, 74, 74}));
    }

    /** Every framebuffer pixel maps to within a pixel of where the pack drew it. */
    private static void assertMaps(PackRenderRegion region, int width, int height, double scaleX, double scaleY, Anchor anchor) {
        for (int x = 0; x < width; x += width / 16) {
            double truth = anchor.source(x + 0.5D, width, scaleX);
            assertEquals("x " + x + " at scale " + scaleX, truth, region.sourceX((x + 0.5D) / width) * width, 1.0D);
        }
        for (int y = 0; y < height; y += height / 16) {
            double truth = anchor.source(y + 0.5D, height, scaleY);
            assertEquals("y " + y + " at scale " + scaleY, truth, region.sourceY((y + 0.5D) / height) * height, 1.0D);
        }
    }

    /** The rectangle a pack drawing at {@code scale} from {@code anchor} covers, rasterised to whole pixels, then fitted. */
    private static PackRenderRegion measure(int width, int height, double scaleX, double scaleY, Anchor anchor) {
        double[] expected = expected(width, height);
        int[] measured = {cover(anchor.source(expected[0], width, scaleX)), cover(anchor.source(expected[1], height, scaleY)),
            cover(anchor.source(expected[2], width, scaleX)) - 1, cover(anchor.source(expected[3], height, scaleY)) - 1};
        return PackRenderRegion.fit(width, height, expected, measured);
    }

    private static double[] expected(int width, int height) {
        return new double[]{(1.0D - QUAD) * 0.5D * width, (1.0D - QUAD) * 0.5D * height, (1.0D + QUAD) * 0.5D * width, (1.0D + QUAD) * 0.5D * height};
    }

    /** The first pixel whose centre a rasterised edge at {@code edge} covers. */
    private static int cover(double edge) {
        return (int) Math.ceil(edge - 0.5D);
    }

    private enum Anchor {
        LOWER_LEFT,
        CENTRE;

        double source(double pixel, int size, double scale) {
            return this == LOWER_LEFT ? pixel * scale : (pixel - size * 0.5D) * scale + size * 0.5D;
        }
    }
}
