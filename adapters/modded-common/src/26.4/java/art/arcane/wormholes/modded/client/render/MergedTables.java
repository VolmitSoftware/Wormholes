package art.arcane.wormholes.modded.client.render;

import art.arcane.optics.render.table.FrameTable;
import art.arcane.optics.render.table.ProjectionTable;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/**
 * The per-frame tables a merged frame reads: the projection table, every projection's cameras, every sub-draw's row and
 * mesh offset and every projection's lightmap parameters in one frame table texture, and beside it the indirect
 * commands of the multi-draws or the pull entries that stand in for them. Each is written once a frame, only the parts
 * whose bytes changed are sent, and each grows with what the frame needs.
 */
final class MergedTables implements AutoCloseable {
    static final String FRAME = "FrameTable";
    static final String PULLS = "ProjectionPulls";
    static final String SHORT_INDICES = "PulledShortIndices";
    static final String INT_INDICES = "PulledIntIndices";
    static final String VERTICES = "PulledVertices";
    static final String COLORS = "PulledColors";
    static final GpuFormat PULL_FORMAT = GpuFormat.RGBA32_UINT;
    static final int TEXEL_USAGE = GpuBuffer.USAGE_UNIFORM_TEXEL_BUFFER | GpuBuffer.USAGE_COPY_DST;
    static final int COMMAND_USAGE = GpuBuffer.USAGE_INDIRECT_PARAMETERS | GpuBuffer.USAGE_COPY_DST;

    final Frame frame = new Frame();
    final Table commands = new Table("Projection draw commands", COMMAND_USAGE);
    final Table pulls = new Table("Projection pulls", TEXEL_USAGE);
    private long uploadedBytes;
    private int uploads;

    /** Bytes sent to the device since the last call, and how many writes carried them; resets both. */
    long takeUploadedBytes() {
        long bytes = uploadedBytes;
        uploadedBytes = 0L;
        return bytes;
    }

    int takeUploads() {
        int count = uploads;
        uploads = 0;
        return count;
    }

    private void sent(long bytes) {
        uploadedBytes += bytes;
        uploads++;
    }

    @Override
    public void close() {
        frame.close();
        commands.close();
        pulls.close();
    }

    /**
     * The frame table texture and its CPU staging copy, laid out by {@link FrameTable}. {@link #stage} hands out the
     * staging floats for a layout; {@link #upload} sends the texture rows whose contents changed.
     */
    final class Frame implements AutoCloseable {
        private static final int ROW_BYTES = FrameTable.WIDTH * ProjectionTable.FLOATS_PER_TEXEL * Float.BYTES;
        private GpuTexture texture;
        private GpuTextureView view;
        private ByteBuffer staging;
        private ByteBuffer sent;
        private int sentBytes = -1;
        private FrameTable.Layout layout;
        private FrameTable.Layout sentLayout;

        /** Staging floats for {@code layout}, zeroed, with the header written; table {@code t} starts at float {@code 4 * start}. */
        FloatBuffer stage(FrameTable.Layout layout) {
            this.layout = layout;
            int rows = Math.max(1, layout.rows());
            if (texture == null || texture.getHeight(0) < rows) {
                int limit = RenderSystem.getDevice().getDeviceInfo().limits().maxTextureSize();
                if (rows > limit) {
                    throw new IllegalStateException("Merged frame table exceeds the device's texture size");
                }
                int grown = texture == null ? rows : Math.min(limit, Math.max(rows, texture.getHeight(0) * 2));
                close();
                texture = RenderSystem.getDevice().createTexture("Wormholes merged frame table", GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING,
                    GpuFormat.RGBA32_FLOAT, FrameTable.WIDTH, grown, 1, 1);
                view = RenderSystem.getDevice().createTextureView(texture);
                staging = MemoryUtil.memAlloc(Math.multiplyExact(grown, ROW_BYTES)).order(ByteOrder.LITTLE_ENDIAN);
                sent = MemoryUtil.memAlloc(Math.multiplyExact(grown, ROW_BYTES));
            }
            int bytes = rows * ROW_BYTES;
            staging.clear();
            MemoryUtil.memSet(MemoryUtil.memAddress(staging), 0, bytes);
            staging.limit(bytes);
            FloatBuffer floats = staging.asFloatBuffer();
            layout.writeHeader(floats);
            return floats;
        }

        /** Whether the {@code texels} texels from {@code start} differ from what the texture holds. */
        boolean changed(int start, int texels) {
            if (sentLayout == null || !sentLayout.equals(layout)) {
                return true;
            }
            int from = start * ProjectionTable.FLOATS_PER_TEXEL * Float.BYTES;
            int bytes = texels * ProjectionTable.FLOATS_PER_TEXEL * Float.BYTES;
            return !staging.slice(from, bytes).equals(sent.slice(from, bytes));
        }

        /** Sends each run of staged rows that differs from what the texture holds; false when none did. */
        boolean upload() {
            int rows = staging.limit() / ROW_BYTES;
            int sentRows = Math.max(0, sentBytes) / ROW_BYTES;
            boolean any = false;
            int row = 0;
            while (row < rows) {
                if (row < sentRows && !rowChanged(row)) {
                    row++;
                    continue;
                }
                int end = row + 1;
                while (end < rows && (end >= sentRows || rowChanged(end))) {
                    end++;
                }
                int from = row * ROW_BYTES;
                int bytes = (end - row) * ROW_BYTES;
                RenderSystem.getDevice().createCommandEncoder().writeToTexture(texture, staging.slice(from, bytes).order(ByteOrder.LITTLE_ENDIAN),
                    0, 0, 0, row, FrameTable.WIDTH, end - row);
                MemoryUtil.memCopy(MemoryUtil.memAddress(staging, from), MemoryUtil.memAddress(sent, from), bytes);
                sent(bytes);
                any = true;
                row = end;
            }
            sentBytes = Math.max(sentBytes, staging.limit());
            sentLayout = layout;
            return any;
        }

        private boolean rowChanged(int row) {
            int from = row * ROW_BYTES;
            return staging.slice(from, ROW_BYTES).mismatch(sent.slice(from, ROW_BYTES)) >= 0;
        }

        GpuTextureView view() {
            return view;
        }

        @Override
        public void close() {
            if (view != null) {
                view.close();
                view = null;
            }
            if (texture != null) {
                texture.close();
                texture = null;
            }
            if (staging != null) {
                MemoryUtil.memFree(staging);
                staging = null;
            }
            if (sent != null) {
                MemoryUtil.memFree(sent);
                sent = null;
            }
            sentBytes = -1;
            sentLayout = null;
        }
    }

    /**
     * One buffer and its CPU staging copy; {@link #stage} hands out the staging bytes, {@link #upload} sends the span
     * from the first to the last block whose bytes differ from what the buffer holds.
     */
    final class Table implements AutoCloseable {
        private static final int BLOCK_BYTES = 4096;
        private final String label;
        private final int usage;
        private GpuBuffer buffer;
        private ByteBuffer staging;
        private ByteBuffer sent;
        private int sentBytes = -1;
        private long capacity;
        private boolean kept;

        private Table(String label, int usage) {
            this.label = label;
            this.usage = usage;
        }

        /** Staging bytes for {@code bytes}, zeroed, little-endian, positioned at 0 with that limit. */
        ByteBuffer stage(long bytes) {
            return stage(bytes, false);
        }

        /**
         * Staging bytes for {@code bytes}; with {@code keep} they still hold what the last frame staged when the buffer
         * did not have to grow, which {@link #kept} then reports, and are zeroed otherwise.
         */
        ByteBuffer stage(long bytes, boolean keep) {
            long needed = Math.max(16L, bytes);
            kept = keep && buffer != null && needed <= capacity;
            if (kept) {
                staging.clear();
                staging.limit(Math.toIntExact(needed));
                return staging;
            }
            if (buffer == null || needed > capacity) {
                long grown = Math.max(needed, capacity * 2L);
                closeBuffer();
                capacity = grown;
                buffer = RenderSystem.getDevice().createBuffer(() -> label, usage, capacity);
                staging = MemoryUtil.memAlloc(Math.toIntExact(capacity)).order(ByteOrder.LITTLE_ENDIAN);
                sent = MemoryUtil.memAlloc(Math.toIntExact(capacity));
                sentBytes = -1;
            }
            staging.clear();
            MemoryUtil.memSet(staging, 0);
            staging.limit(Math.toIntExact(needed));
            return staging;
        }

        /** Sends the changed span of the staged bytes up to the staging limit; false when the buffer already held them. */
        boolean upload() {
            int bytes = staging.limit();
            int known = Math.max(0, Math.min(sentBytes, bytes));
            int first = -1;
            int last = -1;
            for (int block = 0; block < bytes; block += BLOCK_BYTES) {
                int length = Math.min(BLOCK_BYTES, bytes - block);
                if (block + length > known || staging.slice(block, length).mismatch(sent.slice(block, length)) >= 0) {
                    if (first < 0) {
                        first = block;
                    }
                    last = block + length;
                }
            }
            if (first < 0) {
                return false;
            }
            RenderSystem.getDevice().createCommandEncoder().writeToBuffer(buffer.slice(first, last - first),
                staging.slice(first, last - first).order(ByteOrder.LITTLE_ENDIAN));
            MemoryUtil.memCopy(MemoryUtil.memAddress(staging, first), MemoryUtil.memAddress(sent, first), last - first);
            sentBytes = Math.max(sentBytes, bytes);
            sent(last - first);
            return true;
        }

        boolean kept() {
            return kept;
        }

        GpuBuffer buffer() {
            return buffer;
        }

        GpuBufferSlice slice(long offset, long length) {
            return buffer.slice(offset, length);
        }

        @Override
        public void close() {
            closeBuffer();
            capacity = 0L;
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
            if (sent != null) {
                MemoryUtil.memFree(sent);
                sent = null;
            }
            sentBytes = -1;
        }
    }
}
