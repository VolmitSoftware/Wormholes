package art.arcane.wormholes.modded.client.render;

/** A streamed view's render-distance fog, pulled in to where its received content ends and eased between changes. */
final class PortalFogReach {
    static final float MIN_BLOCKS = 16.0F;
    static final long SHRINK_NANOS = 500_000_000L;
    /** Longer than a shrink so sections inside a grown reach can arrive before the fog uncovers them. */
    static final long GROW_NANOS = 2_000_000_000L;

    private float from = Float.NaN;
    private float to = Float.NaN;
    private boolean fitted;
    private long start;
    private long duration;

    /** The fog distance in chunks for this frame; a view that never had a reach keeps the plain render distance. */
    float distance(int renderDistanceChunks, int reachBlocks, long now) {
        float render = renderDistanceChunks * 16.0F;
        boolean fit = reachBlocks < render;
        float target = fit ? Math.max(MIN_BLOCKS, reachBlocks) : render;
        if (Float.isNaN(to) || target != to && !fit && !fitted) {
            from = target;
            to = target;
            duration = 0L;
        } else if (target != to) {
            float current = blocks(now);
            from = current;
            to = target;
            start = now;
            duration = target < current ? SHRINK_NANOS : GROW_NANOS;
        }
        fitted = fit;
        return blocks(now) / 16.0F;
    }

    private float blocks(long now) {
        if (duration <= 0L || now - start >= duration) {
            return to;
        }
        float progress = Math.max(0.0F, (now - start) / (float) duration);
        return from + (to - from) * progress * progress * (3.0F - 2.0F * progress);
    }
}
