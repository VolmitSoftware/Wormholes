package art.arcane.wormholes.clientgametest;

import art.arcane.optics.render.RenderRole;
import art.arcane.wormholes.modded.client.render.WormholesRenderers;

/**
 * Metal Shaders' eye adaptation, turned off while a test compares colours across frames: it exposes each frame for what the
 * frames before it showed, so the same surface reads brighter or darker depending on where the camera has just looked.
 * Metal Shaders reads the setting on every frame; {@link #restore()} puts back what was set before.
 */
final class MetalAdaptation {
    private static final String KEY = "mcopt.shade.user.autoExposure";
    private final boolean held;
    private final String previous;

    private MetalAdaptation(boolean held, String previous) {
        this.held = held;
        this.previous = previous;
    }

    /** Turns eye adaptation off when Metal Shaders owns shading; otherwise does nothing. */
    static MetalAdaptation off() {
        if (!WormholesRenderers.owns(RenderRole.SHADING, WormholesRenderers.METAL_SHADERS)) {
            return new MetalAdaptation(false, null);
        }
        return new MetalAdaptation(true, System.setProperty(KEY, "0"));
    }

    void restore() {
        if (!held) {
            return;
        }
        if (previous == null) {
            System.clearProperty(KEY);
        } else {
            System.setProperty(KEY, previous);
        }
    }
}
