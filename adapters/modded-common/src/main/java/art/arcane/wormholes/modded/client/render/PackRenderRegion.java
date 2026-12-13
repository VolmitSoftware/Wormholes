package art.arcane.wormholes.modded.client.render;

/**
 * Where a shader pack draws the scene inside its own full-size targets, as an affine map per axis from a framebuffer
 * coordinate (0 to 1, origin at the bottom left) to the coordinate the pack wrote that point at. A pack that upscales
 * (temporal upscaling at a render scale) draws its gbuffers into a scaled region and stretches only its colour to the
 * whole frame in its final pass, so its depth stays in that region.
 */
public record PackRenderRegion(double scaleX, double scaleY, double offsetX, double offsetY) {
    public static final PackRenderRegion IDENTITY = new PackRenderRegion(1.0D, 1.0D, 0.0D, 0.0D);
    /** Edges a measured rectangle may sit from the expected one, in pixels, and still count as drawn where expected. */
    private static final double EDGE_TOLERANCE = 1.0D;

    public PackRenderRegion {
        if (!(scaleX > 0.0D) || !(scaleY > 0.0D) || !Double.isFinite(offsetX) || !Double.isFinite(offsetY) || !Double.isFinite(scaleX)
            || !Double.isFinite(scaleY)) {
            throw new IllegalArgumentException("A pack render region needs positive finite scales and finite offsets");
        }
    }

    /**
     * The region from one rectangle the pack drew: {@code expected} gives its edges in framebuffer pixels where an unscaled
     * renderer puts them (left, bottom, right, top), {@code measured} the first and last pixel the pack covered on each
     * axis (left, bottom, right, top, inclusive). A rectangle found within a pixel of where it was expected is the identity.
     */
    public static PackRenderRegion fit(int width, int height, double[] expected, int[] measured) {
        if (width <= 0 || height <= 0 || expected.length != 4 || measured.length != 4) {
            throw new IllegalArgumentException("A pack render region fit needs a framebuffer size and two rectangles");
        }
        double left = measured[0];
        double bottom = measured[1];
        double right = measured[2] + 1.0D;
        double top = measured[3] + 1.0D;
        if (right <= left || top <= bottom || expected[2] <= expected[0] || expected[3] <= expected[1]) {
            throw new IllegalArgumentException("A pack render region fit needs rectangles with area");
        }
        if (Math.abs(left - expected[0]) <= EDGE_TOLERANCE && Math.abs(right - expected[2]) <= EDGE_TOLERANCE
            && Math.abs(bottom - expected[1]) <= EDGE_TOLERANCE && Math.abs(top - expected[3]) <= EDGE_TOLERANCE) {
            return IDENTITY;
        }
        double scaleX = (right - left) / (expected[2] - expected[0]);
        double scaleY = (top - bottom) / (expected[3] - expected[1]);
        return new PackRenderRegion(scaleX, scaleY, (left - scaleX * expected[0]) / width, (bottom - scaleY * expected[1]) / height);
    }

    public boolean identity() {
        return equals(IDENTITY);
    }

    public double sourceX(double x) {
        return x * scaleX + offsetX;
    }

    public double sourceY(double y) {
        return y * scaleY + offsetY;
    }
}
