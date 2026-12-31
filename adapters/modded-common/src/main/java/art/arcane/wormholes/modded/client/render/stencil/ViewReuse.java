package art.arcane.wormholes.modded.client.render.stencil;

import com.mojang.blaze3d.pipeline.RenderTarget;
import net.minecraft.client.renderer.state.level.CameraRenderState;

import java.util.List;

/** Shows the last image of the views while nothing in it can have changed. This version draws every view in every frame. */
public final class ViewReuse {
    ViewReuse(ViewFrame frame) {
    }

    /** True when the kept image will be shown and the views need no drawing. */
    boolean begin(RenderTarget main, CameraRenderState camera, List<PortalView> visible) {
        return false;
    }

    void drawing(PortalView view) {
    }

    /** The image of this frame misses a view. */
    void spoil() {
    }

    /** Forgets the kept image too. */
    void drop() {
    }

    void store(boolean moving) {
    }

    void close() {
    }
}
