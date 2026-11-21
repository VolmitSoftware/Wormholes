package art.arcane.wormholes.modded.client.render;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.VertexFormat;
import org.lwjgl.PointerBuffer;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL31C;
import org.lwjgl.opengl.GL32C;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.IdentityHashMap;
import java.util.Map;

/**
 * One vertex buffer, vertex array and quad index buffer shared by the opaque section meshes of a vertex format. A
 * section's quads sit in a range of the buffer and draw with a base vertex into the shared quad indices, so a
 * {@link Batch} draws any number of sections in one multi-draw call; a draw call of its own per section is most of the
 * CPU cost of drawing terrain. The pool grows by copying into a larger buffer and releases its GL objects when its last
 * range is freed. Render thread only.
 */
final class PortalMeshPool {
    private static final Map<VertexFormat, PortalMeshPool> POOLS = new IdentityHashMap<>();
    private static final int INITIAL_VERTICES = 1 << 16;
    private static PortalMeshPool bound;

    private final VertexFormat format;
    private final int stride;
    private final int vertexArray;
    private int vertexBuffer;
    private int indexBuffer;
    private final PortalVertexRanges ranges = new PortalVertexRanges(INITIAL_VERTICES);
    private int indexQuads;
    private int used;

    private PortalMeshPool(VertexFormat format) {
        this.format = format;
        stride = format.getVertexSize();
        vertexArray = GlStateManager._glGenVertexArrays();
        vertexBuffer = GlStateManager._glGenBuffers();
        indexBuffer = GlStateManager._glGenBuffers();
        BufferUploader.invalidate();
        GlStateManager._glBindVertexArray(vertexArray);
        try {
            GlStateManager._glBindBuffer(GL15C.GL_ARRAY_BUFFER, vertexBuffer);
            GL15C.glBufferData(GL15C.GL_ARRAY_BUFFER, (long) INITIAL_VERTICES * stride, GL15C.GL_STATIC_DRAW);
            format.setupBufferState();
        } finally {
            GlStateManager._glBindVertexArray(0);
            bound = null;
        }
    }

    /** Stores {@code vertexCount} quad vertices and returns the first vertex of their range. */
    static Range store(ByteBuffer vertices, VertexFormat format, int vertexCount) {
        RenderSystem.assertOnRenderThread();
        PortalMeshPool pool = POOLS.computeIfAbsent(format, PortalMeshPool::new);
        int start = pool.allocate(vertexCount);
        pool.ensureIndices(vertexCount / 4);
        GlStateManager._glBindBuffer(GL15C.GL_ARRAY_BUFFER, pool.vertexBuffer);
        GL15C.glBufferSubData(GL15C.GL_ARRAY_BUFFER, (long) start * pool.stride, vertices);
        pool.used += vertexCount;
        return new Range(pool, start, vertexCount);
    }

    /** Binds the pool's vertex array unless it is bound already. */
    private void bind() {
        if (bound != this) {
            BufferUploader.invalidate();
            GlStateManager._glBindVertexArray(vertexArray);
            bound = this;
        }
    }

    /** The vertex array was unbound or replaced behind the pools' back. */
    static void unbound() {
        bound = null;
    }

    void release(int start, int count) {
        RenderSystem.assertOnRenderThread();
        used -= count;
        if (used == 0) {
            close();
            return;
        }
        ranges.release(start, count);
    }

    private int allocate(int count) {
        int start = ranges.allocate(count);
        if (start < 0) {
            grow(ranges.grownCapacity(count));
            start = ranges.allocate(count);
        }
        return start;
    }

    /** Copies the buffer into one of {@code grown} vertices. */
    private void grow(int grown) {
        int previous = ranges.capacity();
        int replacement = GlStateManager._glGenBuffers();
        GlStateManager._glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, replacement);
        GL15C.glBufferData(GL31C.GL_COPY_WRITE_BUFFER, (long) grown * stride, GL15C.GL_STATIC_DRAW);
        GlStateManager._glBindBuffer(GL31C.GL_COPY_READ_BUFFER, vertexBuffer);
        GL31C.glCopyBufferSubData(GL31C.GL_COPY_READ_BUFFER, GL31C.GL_COPY_WRITE_BUFFER, 0L, 0L, (long) previous * stride);
        GlStateManager._glDeleteBuffers(vertexBuffer);
        vertexBuffer = replacement;
        ranges.grow(grown);
        BufferUploader.invalidate();
        GlStateManager._glBindVertexArray(vertexArray);
        try {
            GlStateManager._glBindBuffer(GL15C.GL_ARRAY_BUFFER, vertexBuffer);
            format.setupBufferState();
        } finally {
            GlStateManager._glBindVertexArray(0);
            bound = null;
        }
    }

    /** Makes the shared indices cover at least {@code quads} quads, two triangles each. */
    private void ensureIndices(int quads) {
        if (quads <= indexQuads) {
            return;
        }
        int size = Math.max(quads, Math.max(indexQuads * 2, 4096));
        ByteBuffer indices = MemoryUtil.memAlloc(size * 6 * Integer.BYTES);
        try {
            IntBuffer view = indices.asIntBuffer();
            for (int quad = 0; quad < size; quad++) {
                int vertex = quad * 4;
                view.put(vertex).put(vertex + 1).put(vertex + 2).put(vertex + 2).put(vertex + 3).put(vertex);
            }
            BufferUploader.invalidate();
            GlStateManager._glBindVertexArray(vertexArray);
            try {
                GlStateManager._glBindBuffer(GL15C.GL_ELEMENT_ARRAY_BUFFER, indexBuffer);
                GL15C.glBufferData(GL15C.GL_ELEMENT_ARRAY_BUFFER, indices, GL15C.GL_STATIC_DRAW);
            } finally {
                GlStateManager._glBindVertexArray(0);
                bound = null;
            }
        } finally {
            MemoryUtil.memFree(indices);
        }
        indexQuads = size;
    }

    private void close() {
        POOLS.remove(format);
        if (bound == this) {
            GlStateManager._glBindVertexArray(0);
            bound = null;
        }
        GlStateManager._glDeleteBuffers(vertexBuffer);
        GlStateManager._glDeleteBuffers(indexBuffer);
        GlStateManager._glDeleteVertexArrays(vertexArray);
    }

    /** A section layer's vertices in a pool. */
    record Range(PortalMeshPool pool, int start, int count) {
    }

    /**
     * Pooled meshes collected to draw in one call with the shader and uniforms the caller has applied. Meshes of
     * another pool than the ones collected draw what is collected first. A draw leaves the pool's vertex array bound.
     */
    static final class Batch implements AutoCloseable {
        private PortalMeshPool pool;
        private IntBuffer counts = MemoryUtil.memAllocInt(256);
        private IntBuffer baseVertices = MemoryUtil.memAllocInt(256);
        /** Every mesh starts at the first of the pool's shared indices. */
        private PointerBuffer offsets = MemoryUtil.memCallocPointer(256);
        private int size;

        void add(Range range, int indexCount) {
            if (pool != range.pool()) {
                draw();
                pool = range.pool();
            }
            if (size == counts.capacity()) {
                int grown = size * 2;
                counts = MemoryUtil.memRealloc(counts, grown);
                baseVertices = MemoryUtil.memRealloc(baseVertices, grown);
                MemoryUtil.memFree(offsets);
                offsets = MemoryUtil.memCallocPointer(grown);
            }
            counts.put(size, indexCount);
            baseVertices.put(size, range.start());
            size++;
        }

        void draw() {
            if (size == 0) {
                return;
            }
            pool.bind();
            GL32C.glMultiDrawElementsBaseVertex(GL11C.GL_TRIANGLES, counts.limit(size), GL11C.GL_UNSIGNED_INT, offsets.limit(size),
                baseVertices.limit(size));
            counts.clear();
            baseVertices.clear();
            offsets.clear();
            size = 0;
        }

        @Override
        public void close() {
            MemoryUtil.memFree(counts);
            MemoryUtil.memFree(baseVertices);
            MemoryUtil.memFree(offsets);
        }
    }
}
