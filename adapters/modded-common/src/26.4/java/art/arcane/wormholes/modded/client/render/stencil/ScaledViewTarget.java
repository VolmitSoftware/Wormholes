package art.arcane.wormholes.modded.client.render.stencil;

import com.mojang.blaze3d.pipeline.RenderTarget;

/** The smaller target a shader pack draws the view behind a small opening into. It stands in for the main target meanwhile. */
public final class ScaledViewTarget {
    private static RenderTarget current;

    private ScaledViewTarget() {
    }

    /** The target of the open view, or null while the main target is drawn into directly. */
    public static RenderTarget current() {
        return current;
    }

    static void show(RenderTarget target) {
        current = target;
    }
}
