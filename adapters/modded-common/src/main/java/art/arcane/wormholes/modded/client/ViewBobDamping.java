package art.arcane.wormholes.modded.client;

/** Takes view bobbing out near an opening, where its sideways movement could push the near plane through. */
final class ViewBobDamping {
    private static final double STILL_BLOCKS = 0.75D;
    private static final double FREE_BLOCKS = 2.5D;
    private static final double RECOVERY_SECONDS = 0.15D;
    private static final double LONGEST_FRAME_SECONDS = 0.1D;
    private static final double SETTLED = 0.999D;

    private double factor = 1.0D;

    /** The share of the bobbing that is left. */
    double factor() {
        return factor;
    }

    void reset() {
        factor = 1.0D;
    }

    /** Drops to the share allowed at {@code distance} at once, but recovers over time. */
    void update(double distance, double seconds) {
        double allowed = allowed(distance);
        if (allowed <= factor) {
            factor = allowed;
            return;
        }
        double elapsed = Math.clamp(seconds, 0.0D, LONGEST_FRAME_SECONDS);
        factor += (allowed - factor) * -Math.expm1(-elapsed / RECOVERY_SECONDS);
        if (factor > SETTLED) {
            factor = 1.0D;
        }
    }

    private static double allowed(double distance) {
        double share = Math.clamp((distance - STILL_BLOCKS) / (FREE_BLOCKS - STILL_BLOCKS), 0.0D, 1.0D);
        return share * share * (3.0D - 2.0D * share);
    }
}
