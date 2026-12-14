package art.arcane.wormholes.modded.client;

import art.arcane.optics.shape.FitMode;
import art.arcane.optics.shape.PlaneShape;
import art.arcane.optics.shape.Shape;
import art.arcane.optics.shape.ShapeMesh;
import art.arcane.optics.shape.Shapes;
import art.arcane.wormholes.modded.client.WormholesClientConfig.OpenAnimation;

/** One reveal per stream registration, shared by native views and streamed projections. */
public record PortalOpening(OpenAnimation mode, long startedNanos) {
    static final long DURATION_NANOS = 600_000_000L;
    private static final int STEPS = 36;
    // Limit transient mesh work independently of the final, full-detail aperture.
    static final int MAX_GRID_CELLS = 4096;

    public Frame frame(long nowNanos) {
        long age = Math.max(0L, nowNanos - startedNanos);
        if (age >= DURATION_NANOS || mode == OpenAnimation.OFF || mode == OpenAnimation.PARTICLES) {
            return Frame.OPEN;
        }
        return new Frame(mode, 1 + (int) (age * STEPS / DURATION_NANOS));
    }

    public record Frame(OpenAnimation mode, int step) {
        public static final Frame OPEN = new Frame(OpenAnimation.OFF, STEPS);

        public boolean active() {
            return mode != OpenAnimation.OFF;
        }

        public ShapeMesh mesh(PlaneShape plane, int subdivisions, long[] mask) {
            if (!active()) {
                return plane.mesh(subdivisions, mask);
            }
            int width = plane.columns();
            int height = plane.rows();
            int budget = (int) Math.sqrt(MAX_GRID_CELLS / ((double) width * height));
            if (budget == 0) {
                return plane.mesh(subdivisions, mask);
            }
            // Sample the centre even at the lowest user quality, so a thin tear can open in a one-block door.
            int detail = Math.min(budget, Math.max(4, subdivisions + (subdivisions & 1)));
            return clipped(plane).mesh(detail, mask);
        }

        PlaneShape clipped(PlaneShape plane) {
            double t = step / (double) STEPS;
            double progress = t * t * (3 - 2 * t);
            Shape reveal = switch (mode) {
                case TEAR -> tear(t);
                case SINGULARITY -> Shapes.circle(Math.sqrt(2) * progress);
                case IRIS -> Shapes.regularPolygon(7, 1.58 * progress, 60 * (1 - progress));
                case ROTATE -> Shapes.rectangle(2 * progress, 2 * progress).rotated(135 * (1 - progress));
                case PARTICLES, OFF -> Shapes.FULL;
            };
            // The reveal is normalized to the opening. Preserve the original shape's fit and orientation.
            int width = plane.columns();
            int height = plane.rows();
            if (!plane.isFull()) {
                var toUnit = PlaneShape.full(width, height).placement().inverse().compose(plane.placement());
                reveal = reveal.intersect(plane.shape().transformed(toUnit));
            }
            return PlaneShape.fit(reveal, FitMode.STRETCH, width, height);
        }

        private static Shape tear(double t) {
            // A jagged vertical split races to both ends, then the lips peel back to the frame.
            double reach = Math.min(1.1, 3.5 * t);
            double spread = Math.max(0, (t - .2) / .8);
            double width = .036 + spread * spread * (3 - 2 * spread);
            double roughness = .10 * (1 - spread);
            double tip = Math.max(.006, width - .26 * (1 - spread));
            return Shapes.polygon(
                -tip, -reach, tip, -reach, width, -.55 * reach, width + roughness, -.18 * reach,
                width, .22 * reach, width + roughness, .54 * reach, tip, reach, -tip, reach,
                -width, .52 * reach, -width - roughness, .21 * reach, -width, -.22 * reach,
                -width - roughness, -.6 * reach);
        }
    }
}
