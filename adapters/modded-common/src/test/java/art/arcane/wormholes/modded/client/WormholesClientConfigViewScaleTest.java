package art.arcane.wormholes.modded.client;

import art.arcane.optics.render.ViewResolution;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class WormholesClientConfigViewScaleTest {
    @Test
    public void shadedViewsRenderAtFullResolutionByDefault() {
        WormholesClientConfig defaults = new WormholesClientConfig();
        defaults.normalize();
        assertEquals(1.0D, defaults.shadedViewScale, 0.0D);
    }

    @Test
    public void shadedViewScaleIsClampedToHalfThroughFull() {
        WormholesClientConfig low = new WormholesClientConfig();
        low.shadedViewScale = 0.1D;
        low.normalize();
        assertEquals(ViewResolution.MIN_SHADED_SCALE, low.shadedViewScale, 0.0D);

        WormholesClientConfig high = new WormholesClientConfig();
        high.shadedViewScale = 2.0D;
        high.normalize();
        assertEquals(1.0D, high.shadedViewScale, 0.0D);

        WormholesClientConfig invalid = new WormholesClientConfig();
        invalid.shadedViewScale = Double.NaN;
        invalid.normalize();
        assertEquals(1.0D, invalid.shadedViewScale, 0.0D);

        WormholesClientConfig scaled = new WormholesClientConfig();
        scaled.shadedViewScale = 0.75D;
        scaled.normalize();
        assertEquals(0.75D, scaled.shadedViewScale, 0.0D);
    }

    @Test
    public void nestedViewsHalveEachLevelByDefaultAndClamp() {
        WormholesClientConfig defaults = new WormholesClientConfig();
        defaults.normalize();
        assertEquals(0.5D, defaults.nestedViewScale, 0.0D);

        WormholesClientConfig low = new WormholesClientConfig();
        low.nestedViewScale = 0.0D;
        low.normalize();
        assertEquals(ViewResolution.MIN_NESTED_SCALE, low.nestedViewScale, 0.0D);

        WormholesClientConfig invalid = new WormholesClientConfig();
        invalid.nestedViewScale = Double.POSITIVE_INFINITY;
        invalid.normalize();
        assertEquals(ViewResolution.DEFAULT_NESTED_SCALE, invalid.nestedViewScale, 0.0D);

        WormholesClientConfig high = new WormholesClientConfig();
        high.nestedViewScale = 3.0D;
        high.normalize();
        assertEquals(1.0D, high.nestedViewScale, 0.0D);
    }
}
