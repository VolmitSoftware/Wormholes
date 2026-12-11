package art.arcane.wormholes.modded.client.render;

import art.arcane.optics.render.counters.FrameCounters;
import art.arcane.optics.render.counters.GpuSpan;
import art.arcane.optics.render.counters.GpuTiming;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.logging.LogUtils;
import com.mojang.renderpearl.api.commands.GpuQueryPool;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL33C;
import org.slf4j.Logger;

import java.util.Arrays;
import java.util.OptionalLong;

/**
 * GPU time between projection passes. Each frame writes into its own slot of a ring and a slot is only written again
 * once every result in it has been read, so results arrive at least one frame late and reading never waits on the GPU;
 * a frame whose slot is still in flight goes untimed. The renderer's timestamp queries are used first. When they do
 * not advance (Apple's OpenGL reports every timestamp as the same value) the OpenGL backend switches to
 * {@code GL_TIME_ELAPSED} queries around each span; any other backend reports GPU time as unavailable.
 */
final class PortalGpuTimer implements AutoCloseable {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int SLOTS = 6;
    private static final int INITIAL_QUERIES = 64;
    private static final String OPENGL = "OpenGL";

    private final Slot[] slots = new Slot[SLOTS];
    private Mode mode = Mode.TIMESTAMPS;
    private Slot active;
    private long frame;

    /** Delivers the oldest finished slot's spans to the frame now starting, then opens this frame's slot. */
    void beginFrame(FrameCounters counters) {
        idle();
        if (mode == Mode.UNAVAILABLE) {
            counters.gpuTiming(GpuTiming.UNAVAILABLE);
            return;
        }
        Slot oldest = null;
        for (Slot slot : slots) {
            if (slot != null && slot.pending && (oldest == null || slot.frame < oldest.frame)) {
                oldest = slot;
            }
        }
        if (oldest == null) {
            counters.gpuTiming(GpuTiming.UNAVAILABLE);
        } else if (deliver(oldest, counters)) {
            counters.gpuTiming(GpuTiming.MEASURED);
        } else {
            counters.gpuTiming(mode == Mode.UNAVAILABLE ? GpuTiming.UNAVAILABLE : GpuTiming.PENDING);
        }
        if (mode == Mode.UNAVAILABLE) {
            return;
        }
        int index = (int) (frame % SLOTS);
        Slot slot = slots[index];
        if (slot != null && slot.pending) {
            return;
        }
        try {
            if (slot == null || slot.overflowed) {
                int capacity = slot == null ? INITIAL_QUERIES : slot.spans.length * 2;
                if (slot != null) {
                    slot.close();
                }
                slot = new Slot(mode, capacity);
                slots[index] = slot;
            }
        } catch (RuntimeException failure) {
            LOGGER.info("GPU timing unavailable for portal counters: {}", failure.toString());
            mode = Mode.UNAVAILABLE;
            close();
            return;
        }
        slot.written = 0;
        slot.frame = frame++;
        active = slot;
    }

    /** Opens a span without ending one. */
    void start() {
        Slot slot = active;
        if (slot == null) {
            return;
        }
        if (slot.mode == Mode.TIMESTAMPS) {
            write(slot, null);
        } else {
            slot.endElapsed(null);
            slot.beginElapsed();
        }
    }

    /** Ends the span opened by the previous mark or start of this frame and opens the next. */
    void mark(GpuSpan span) {
        Slot slot = active;
        if (slot == null) {
            return;
        }
        if (slot.mode == Mode.TIMESTAMPS) {
            write(slot, span);
        } else {
            slot.endElapsed(span);
            slot.beginElapsed();
        }
    }

    /** Ends the open span without attributing it, so no query stays open over work that is not portal rendering. */
    void stop() {
        Slot slot = active;
        if (slot != null && slot.mode == Mode.ELAPSED) {
            slot.endElapsed(null);
        }
    }

    /** Stops timing until the next timed frame; what this frame already recorded stays in flight until it is read. */
    void idle() {
        Slot slot = active;
        active = null;
        if (slot == null) {
            return;
        }
        if (slot.mode == Mode.ELAPSED) {
            slot.endElapsed(null);
        }
        if (slot.written > 0) {
            slot.pending = true;
        }
    }

    private static void write(Slot slot, GpuSpan span) {
        if (slot.written == slot.spans.length) {
            slot.overflowed = true;
            return;
        }
        slot.spans[slot.written] = span;
        RenderSystem.getDevice().createCommandEncoder().writeTimestamp(slot.pool, slot.written);
        slot.written++;
    }

    private boolean deliver(Slot slot, FrameCounters counters) {
        long[] values = slot.values();
        if (values == null) {
            return false;
        }
        slot.pending = false;
        if (slot.mode == Mode.TIMESTAMPS) {
            if (Arrays.asList(slot.spans).contains(GpuSpan.DESTINATION) && Arrays.stream(values).allMatch(value -> value == values[0])) {
                fallBack();
                return false;
            }
            double period = RenderSystem.getDevice().getDeviceInfo().timestampPeriod();
            for (int index = 1; index < values.length; index++) {
                if (slot.spans[index] != null) {
                    counters.gpu(slot.spans[index], Math.max(0L, Math.round((values[index] - values[index - 1]) * period)));
                }
            }
        } else {
            for (int index = 0; index < values.length; index++) {
                if (slot.spans[index] != null) {
                    counters.gpu(slot.spans[index], values[index]);
                }
            }
        }
        Arrays.fill(slot.spans, null);
        return true;
    }

    private void fallBack() {
        boolean opengl = OPENGL.equals(RenderSystem.getDevice().getDeviceInfo().backendName());
        LOGGER.info("Renderer timestamps do not advance on {}; portal GPU timing {}", RenderSystem.getDevice().getDeviceInfo().backendName(),
            opengl ? "uses GL_TIME_ELAPSED queries" : "is unavailable");
        close();
        mode = opengl ? Mode.ELAPSED : Mode.UNAVAILABLE;
    }

    @Override
    public void close() {
        active = null;
        for (int index = 0; index < slots.length; index++) {
            if (slots[index] != null) {
                slots[index].close();
                slots[index] = null;
            }
        }
    }

    private enum Mode {
        TIMESTAMPS,
        ELAPSED,
        UNAVAILABLE
    }

    private static final class Slot {
        private final Mode mode;
        private final GpuQueryPool pool;
        private final int[] queries;
        private final GpuSpan[] spans;
        private int written;
        private long frame;
        private boolean open;
        private boolean pending;
        private boolean overflowed;

        private Slot(Mode mode, int capacity) {
            this.mode = mode;
            this.spans = new GpuSpan[capacity];
            if (mode == Mode.TIMESTAMPS) {
                pool = RenderSystem.getDevice().createTimestampQueryPool(capacity);
                queries = null;
            } else {
                pool = null;
                queries = new int[capacity];
                GL15C.glGenQueries(queries);
            }
        }

        // Apple's OpenGL times the command buffers committed inside a GL_TIME_ELAPSED bracket, so work still queued
        // when a query begins or ends lands in another span; flushing at each boundary commits it to its own span
        private void beginElapsed() {
            if (written == queries.length) {
                overflowed = true;
                return;
            }
            GL11C.glFlush();
            GL15C.glBeginQuery(GL33C.GL_TIME_ELAPSED, queries[written]);
            open = true;
        }

        private void endElapsed(GpuSpan span) {
            if (!open) {
                return;
            }
            GL11C.glFlush();
            GL15C.glEndQuery(GL33C.GL_TIME_ELAPSED);
            spans[written++] = span;
            open = false;
        }

        /** Every result of the slot, or null while any is still in flight. */
        private long[] values() {
            long[] values = new long[written];
            if (mode == Mode.TIMESTAMPS) {
                OptionalLong[] results = pool.getValues(0, written);
                for (int index = 0; index < written; index++) {
                    if (results[index].isEmpty()) {
                        return null;
                    }
                    values[index] = results[index].getAsLong();
                }
                return values;
            }
            for (int index = 0; index < written; index++) {
                if (GL15C.glGetQueryObjecti(queries[index], GL15C.GL_QUERY_RESULT_AVAILABLE) == GL15C.GL_FALSE) {
                    return null;
                }
            }
            for (int index = 0; index < written; index++) {
                values[index] = GL33C.glGetQueryObjectui64(queries[index], GL15C.GL_QUERY_RESULT);
            }
            return values;
        }

        private void close() {
            if (pool != null) {
                pool.close();
            } else {
                GL15C.glDeleteQueries(queries);
            }
        }
    }
}
