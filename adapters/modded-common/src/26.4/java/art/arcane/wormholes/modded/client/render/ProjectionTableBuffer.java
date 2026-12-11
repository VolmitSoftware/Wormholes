package art.arcane.wormholes.modded.client.render;

import art.arcane.optics.render.table.ProjectionRow;
import art.arcane.optics.render.table.ProjectionTable;
import art.arcane.optics.render.table.ProjectionTablePacker;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.RenderPass;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.List;

/**
 * The projection table as one RGBA32F texel buffer, uploaded once per frame, and the per-draw row constant the table
 * shaders read it with. The buffer grows with the row count; the only limit is the device's texel buffer size.
 */
final class ProjectionTableBuffer implements AutoCloseable {
    static final String UNIFORM = "ProjectionTable";
    static final GpuFormat FORMAT = GpuFormat.RGBA32_FLOAT;
    static final int USAGE = GpuBuffer.USAGE_UNIFORM_TEXEL_BUFFER | GpuBuffer.USAGE_COPY_DST;
    static final int DRAW_CONSTANT_BYTES = 16;

    private final ByteBuffer drawConstant = MemoryUtil.memAlloc(DRAW_CONSTANT_BYTES);
    private GpuBuffer buffer;
    private ByteBuffer staging;
    private int capacity;

    /** The rows a buffer of {@code current} rows should hold to fit {@code needed}: doubling, at most {@code maxRows}. */
    static int capacity(int current, int needed, int maxRows) {
        if (needed <= current && current > 0) {
            return current;
        }
        long grown = Math.max((long) needed, (long) current * 2L);
        return (int) Math.max(1L, Math.min(grown, (long) maxRows));
    }

    static int maxRows(int maxTexelBufferElements) {
        return maxTexelBufferElements / ProjectionTable.ROW_TEXELS;
    }

    static boolean fits(int rows, int maxTexelBufferElements) {
        return rows <= maxRows(maxTexelBufferElements);
    }

    /** Writes {@code row} as the draw constant, leaving the buffer at position 0 with all sixteen bytes remaining. */
    static void drawConstant(ByteBuffer constant, int row) {
        constant.clear();
        constant.putInt(0, row).putInt(4, 0).putInt(8, 0).putInt(12, 0);
        constant.limit(DRAW_CONSTANT_BYTES);
    }

    static int deviceMaxTexelBufferElements() {
        return RenderSystem.getDevice().getDeviceInfo().limits().maxTexelBufferElements();
    }

    /** Uploads {@code rows}, which must fit the device ({@link #fits}). */
    void upload(List<ProjectionRow> rows) {
        int needed = rows.size();
        int grown = capacity(capacity, needed, maxRows(deviceMaxTexelBufferElements()));
        if (buffer == null || grown != capacity) {
            closeBuffer();
            capacity = grown;
            buffer = RenderSystem.getDevice().createBuffer(() -> "Projection table", USAGE, ProjectionTable.bytes(capacity));
            staging = MemoryUtil.memAlloc(Math.toIntExact(ProjectionTable.bytes(capacity)));
        }
        if (needed == 0) {
            return;
        }
        staging.clear();
        ProjectionTablePacker.pack(rows, staging.asFloatBuffer());
        staging.limit(Math.toIntExact(ProjectionTable.bytes(needed)));
        RenderSystem.getDevice().createCommandEncoder().writeToBuffer(buffer.slice(0L, ProjectionTable.bytes(needed)), staging);
    }

    /** Binds the table and pushes {@code row}; call after every {@code setPipeline} of a table pipeline. */
    void bind(RenderPass pass, int row) {
        pass.setUniform(UNIFORM, buffer);
        drawConstant(drawConstant, row);
        pass.pushConstants(drawConstant);
    }

    GpuBuffer buffer() {
        return buffer;
    }

    boolean ready() {
        return buffer != null && !buffer.isClosed();
    }

    @Override
    public void close() {
        closeBuffer();
        capacity = 0;
        MemoryUtil.memFree(drawConstant);
    }

    private void closeBuffer() {
        if (buffer != null) {
            buffer.close();
            buffer = null;
        }
        if (staging != null) {
            MemoryUtil.memFree(staging);
            staging = null;
        }
    }
}
