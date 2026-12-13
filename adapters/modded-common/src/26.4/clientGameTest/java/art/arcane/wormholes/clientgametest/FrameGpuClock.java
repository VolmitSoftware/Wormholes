package art.arcane.wormholes.clientgametest;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.commands.GpuQueryPool;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL33C;

import java.util.Arrays;
import java.util.OptionalLong;

/**
 * GPU time of whole frames: the device's timestamp queries at the start and end of each frame, or on OpenGL, where
 * Apple's timestamps do not advance, {@code GL_TIME_ELAPSED} queries. A ring of slots is read only once a slot's
 * results are available, so reading never waits on the GPU. Render thread only.
 */
final class FrameGpuClock {
    private static final int SLOTS = 8;
    private static final String OPENGL = "OpenGL";
    private static final int[] FRAMES = new int[SLOTS];
    private static final boolean[] PENDING = new boolean[SLOTS];
    private static final GpuQueryPool[] POOLS = new GpuQueryPool[SLOTS];
    private static final int[] QUERIES = new int[SLOTS];
    private static boolean elapsed;
    private static boolean created;
    private static boolean open;
    private static int next;

    private FrameGpuClock() {
    }

    static void start() {
        if (!created) {
            elapsed = OPENGL.equals(RenderSystem.getDevice().getDeviceInfo().backendName());
            if (elapsed) {
                GL15C.glGenQueries(QUERIES);
            } else {
                for (int slot = 0; slot < SLOTS; slot++) {
                    POOLS[slot] = RenderSystem.getDevice().createTimestampQueryPool(2);
                }
            }
            created = true;
        }
        Arrays.fill(PENDING, false);
        open = false;
    }

    static void stop() {
        if (open && elapsed) {
            GL15C.glEndQuery(GL33C.GL_TIME_ELAPSED);
        }
        open = false;
        Arrays.fill(PENDING, false);
    }

    static void frameStarted(int frame) {
        if (!created || open || PENDING[next]) {
            return;
        }
        if (elapsed) {
            GL11C.glFlush();
            GL15C.glBeginQuery(GL33C.GL_TIME_ELAPSED, QUERIES[next]);
        } else {
            RenderSystem.getDevice().createCommandEncoder().writeTimestamp(POOLS[next], 0);
        }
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
        if (elapsed) {
            GL11C.glFlush();
            GL15C.glEndQuery(GL33C.GL_TIME_ELAPSED);
        } else {
            RenderSystem.getDevice().createCommandEncoder().writeTimestamp(POOLS[next], 1);
        }
        PENDING[next] = true;
        next = (next + 1) % SLOTS;
        open = false;
    }

    static void poll() {
        for (int slot = 0; slot < SLOTS; slot++) {
            if (!PENDING[slot]) {
                continue;
            }
            if (elapsed) {
                if (GL15C.glGetQueryObjecti(QUERIES[slot], GL15C.GL_QUERY_RESULT_AVAILABLE) != GL15C.GL_FALSE) {
                    CrossingHitchTap.gpuResult(FRAMES[slot], GL33C.glGetQueryObjectui64(QUERIES[slot], GL15C.GL_QUERY_RESULT));
                    PENDING[slot] = false;
                }
                continue;
            }
            OptionalLong[] values = POOLS[slot].getValues(0, 2);
            if (values[0].isPresent() && values[1].isPresent()) {
                double period = RenderSystem.getDevice().getDeviceInfo().timestampPeriod();
                CrossingHitchTap.gpuResult(FRAMES[slot], Math.max(0L, Math.round((values[1].getAsLong() - values[0].getAsLong()) * period)));
                PENDING[slot] = false;
            }
        }
    }

    static String mode() {
        return elapsed ? "gl-time-elapsed" : "device-timestamps";
    }
}
