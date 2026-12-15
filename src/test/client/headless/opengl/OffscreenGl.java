package art.arcane.wormholes.test;

import org.lwjgl.opengl.GL;
import org.lwjgl.system.MemoryStack;

import static org.lwjgl.opengl.CGL.*;
import static org.lwjgl.opengl.GL33C.*;

/** A CGL context with no drawable. Each probe supplies its own framebuffer. */
public final class OffscreenGl {
    @FunctionalInterface
    public interface Test {
        void run() throws Exception;
    }

    private OffscreenGl() {}

    private static void check(int code) {
        if (code != 0) throw new IllegalStateException("CGL " + code);
    }

    public static void run(Test test) throws Exception {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var format = stack.callocPointer(1);
            var context = stack.callocPointer(1);
            check(CGLChoosePixelFormat(new int[] {kCGLPFAOpenGLProfile, kCGLOGLPVersion_3_2_Core, kCGLPFAAccelerated,
                kCGLPFAAllowOfflineRenderers, 0}, format, new int[1]));
            try {
                check(CGLCreateContext(format.get(0), 0, context));
            } finally {
                check(CGLDestroyPixelFormat(format.get(0)));
            }
            try {
                check(CGLSetCurrentContext(context.get(0)));
                GL.createCapabilities();
                System.out.println(glGetString(GL_RENDERER) + " OpenGL " + glGetString(GL_VERSION));
                test.run();
            } finally {
                GL.setCapabilities(null);
                check(CGLSetCurrentContext(0));
                check(CGLDestroyContext(context.get(0)));
            }
        }
    }
}
