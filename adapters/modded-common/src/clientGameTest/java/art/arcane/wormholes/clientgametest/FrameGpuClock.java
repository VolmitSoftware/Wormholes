package art.arcane.wormholes.clientgametest;

import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL33C;

import java.util.Arrays;

/**
 * GPU time of whole frames with {@code GL_TIME_ELAPSED} queries in a ring, read only once available so reading never
 * waits on the GPU. Render thread only.
 */
final class FrameGpuClock {
    private static final int SLOTS = 8;
    private static final int[] QUERIES = new int[SLOTS];
    private static final int[] FRAMES = new int[SLOTS];
    private static final boolean[] PENDING = new boolean[SLOTS];
    private static boolean created;
    private static boolean open;
    private static int next;

    private FrameGpuClock() {
    }

    static void start() {
        if (!created) {
            GL15C.glGenQueries(QUERIES);
            created = true;
        }
        Arrays.fill(PENDING, false);
        open = false;
    }

    static void stop() {
        if (open) {
            GL15C.glEndQuery(GL33C.GL_TIME_ELAPSED);
            open = false;
        }
        Arrays.fill(PENDING, false);
    }

    static void frameStarted(int frame) {
        if (!created || open || PENDING[next]) {
            return;
        }
        GL11C.glFlush();
        GL15C.glBeginQuery(GL33C.GL_TIME_ELAPSED, QUERIES[next]);
        FRAMES[next] = frame;
        open = true;
    }

    /** Closes the open query. The result of a frame that was not recorded is dropped. */
    static void frameEnded(boolean recorded) {
        if (!open) {
            return;
        }
        if (!recorded) {
            FRAMES[next] = -1;
        }
        GL11C.glFlush();
        GL15C.glEndQuery(GL33C.GL_TIME_ELAPSED);
        PENDING[next] = true;
        next = (next + 1) % SLOTS;
        open = false;
    }

    static void poll() {
        for (int slot = 0; slot < SLOTS; slot++) {
            if (PENDING[slot] && GL15C.glGetQueryObjecti(QUERIES[slot], GL15C.GL_QUERY_RESULT_AVAILABLE) != GL15C.GL_FALSE) {
                CrossingHitchTap.gpuResult(FRAMES[slot], GL33C.glGetQueryObjectui64(QUERIES[slot], GL15C.GL_QUERY_RESULT));
                PENDING[slot] = false;
            }
        }
    }

    static String mode() {
        return "gl-time-elapsed";
    }
}
