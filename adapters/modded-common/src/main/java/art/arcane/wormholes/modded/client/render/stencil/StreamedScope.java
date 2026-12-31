package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.wormholes.modded.client.render.iris.IrisClipUniforms;
import org.lwjgl.opengl.GL11C;

/** Lets the streamed mesh renderer draw with its own GL state in the middle of a layer and puts the state of the layer back. */
public final class StreamedScope implements AutoCloseable {
    private final IrisClipUniforms.State clipping = IrisClipUniforms.capture();
    private final boolean stencil = GL11C.glIsEnabled(GL11C.GL_STENCIL_TEST);
    private final int function = GL11C.glGetInteger(GL11C.GL_STENCIL_FUNC);
    private final int reference;
    private final int valueMask = GL11C.glGetInteger(GL11C.GL_STENCIL_VALUE_MASK);
    private final int writeMask = GL11C.glGetInteger(GL11C.GL_STENCIL_WRITEMASK);
    private final int fail = GL11C.glGetInteger(GL11C.GL_STENCIL_FAIL);
    private final int depthFail = GL11C.glGetInteger(GL11C.GL_STENCIL_PASS_DEPTH_FAIL);
    private final int depthPass = GL11C.glGetInteger(GL11C.GL_STENCIL_PASS_DEPTH_PASS);
    private final int frontFace = GL11C.glGetInteger(GL11C.GL_FRONT_FACE);

    StreamedScope(int depth) {
        reference = depth;
        IrisClipUniforms.release();
        ApertureStencil.leave(0);
        ApertureStencil.clipping(false);
        ApertureStencil.frontFace(false);
    }

    @Override
    public void close() {
        GL11C.glStencilFunc(function, reference, valueMask);
        GL11C.glStencilMask(writeMask);
        GL11C.glStencilOp(fail, depthFail, depthPass);
        if (stencil) {
            GL11C.glEnable(GL11C.GL_STENCIL_TEST);
        } else {
            GL11C.glDisable(GL11C.GL_STENCIL_TEST);
        }
        GL11C.glFrontFace(frontFace);
        clipping.restore();
    }
}
