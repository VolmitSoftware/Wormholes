package art.arcane.wormholes.clientgametest;

import com.mojang.renderpearl.backend.opengl.FrameBufferAttachment;
import net.irisshaders.iris.targets.RenderTarget;

/** Iris 1.12.4 for 26.4 no longer exposes OpenGL texture names, so the names come from its texture views on the OpenGL device. */
public final class IrisTextureNames {
    private IrisTextureNames() {
    }

    public static int main(RenderTarget target) {
        return ((FrameBufferAttachment) target.getTextureView(false, false).texture()).glId();
    }

    public static int alternate(RenderTarget target) {
        return ((FrameBufferAttachment) target.getTextureView(true, false).texture()).glId();
    }
}
