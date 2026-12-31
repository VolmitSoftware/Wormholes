package art.arcane.wormholes.modded.client.render.stencil;

import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL30C;

/** The stencil test, the clip distance and the winding of the views. OpenGL only, on the render thread. */
public final class ApertureStencil {
    private static final int BITS = 0xFF;

    private ApertureStencil() {
    }

    public static void clear() {
        GL11C.glStencilMask(BITS);
        GL11C.glClearStencil(0);
        GL11C.glClear(GL11C.GL_STENCIL_BUFFER_BIT);
    }

    /** Raises the pixels of the level {@code outer} that pass the depth test. */
    public static void open(int outer) {
        test(GL11C.GL_EQUAL, outer, GL11C.GL_KEEP, GL11C.GL_INCR);
    }

    /** Draws only where the stencil holds {@code reference}, without changing it. */
    public static void inside(int reference) {
        test(GL11C.GL_EQUAL, reference, GL11C.GL_KEEP, GL11C.GL_KEEP);
    }

    /** Lowers every pixel above {@code outer} back to it, whether or not it passes the depth test. */
    public static void close(int outer) {
        // OpenGL compares the reference with the stored value in this order: outer < stored.
        test(GL11C.GL_LESS, outer, GL11C.GL_REPLACE, GL11C.GL_REPLACE);
    }

    /** Continues drawing at {@code reference}; the root level draws without a stencil test. */
    public static void leave(int reference) {
        if (reference != 0) {
            inside(reference);
            return;
        }
        test(GL11C.GL_ALWAYS, 0, GL11C.GL_KEEP, GL11C.GL_KEEP);
        GL11C.glDisable(GL11C.GL_STENCIL_TEST);
    }

    public static void clipping(boolean enabled) {
        if (enabled) {
            GL11C.glEnable(GL30C.GL_CLIP_DISTANCE0);
        } else {
            GL11C.glDisable(GL30C.GL_CLIP_DISTANCE0);
        }
    }

    public static boolean clipping() {
        return GL11C.glIsEnabled(GL30C.GL_CLIP_DISTANCE0);
    }

    /** A mirrored view turns every triangle around. */
    public static void frontFace(boolean mirrored) {
        GL11C.glFrontFace(mirrored ? GL11C.GL_CW : GL11C.GL_CCW);
    }

    // The write mask also limits a clear, so it stays open even where nothing is written.
    private static void test(int function, int reference, int depthFail, int pass) {
        GL11C.glEnable(GL11C.GL_STENCIL_TEST);
        GL11C.glStencilMask(BITS);
        GL11C.glStencilFunc(function, reference, BITS);
        GL11C.glStencilOp(GL11C.GL_KEEP, depthFail, pass);
    }
}
