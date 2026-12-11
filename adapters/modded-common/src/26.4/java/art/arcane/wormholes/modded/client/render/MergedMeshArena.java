package art.arcane.wormholes.modded.client.render;

import art.arcane.optics.render.table.RangeAllocator;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.pipeline.IndexType;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Every mesh one merged frame draws, copied into one vertex buffer of one vertex format so a single multi-draw reaches
 * them all. Meshes built without indices share one quad index pattern; sorted meshes keep their own indices in a short
 * or an int index arena, copied again whenever a sort rewrites them. A mesh stays resident while frames draw it and is
 * dropped after a frame that does not. The buffers grow with what a frame needs.
 */
final class MergedMeshArena implements AutoCloseable {
    private final String label;
    private final int stride;
    private final Map<PortalGpuMesh, Placement> resident = new IdentityHashMap<>();
    private final Map<PortalGpuMesh, Boolean> used = new IdentityHashMap<>();
    private final Region vertices;
    private final Region shortIndices;
    private final Region intIndices;
    private GpuBuffer quadIndices;
    private int quadVertices;
    private int epoch;

    MergedMeshArena(String label, int stride) {
        this.label = label;
        this.stride = stride;
        int texels = GpuBuffer.USAGE_COPY_DST | GpuBuffer.USAGE_UNIFORM_TEXEL_BUFFER;
        vertices = new Region(label + " vertices", GpuBuffer.USAGE_VERTEX | texels, stride);
        shortIndices = new Region(label + " short indices", GpuBuffer.USAGE_INDEX | texels, IndexType.SHORT.bytes);
        intIndices = new Region(label + " int indices", GpuBuffer.USAGE_INDEX | texels, IndexType.INT.bytes);
    }

    /**
     * Makes every mesh of {@code meshes} resident with current indices. When the buffers cannot fit them, everything is
     * dropped and the buffers grow to hold the frame's meshes packed from the start.
     */
    void require(List<PortalGpuMesh> meshes) {
        used.clear();
        int largest = 0;
        for (PortalGpuMesh mesh : meshes) {
            used.put(mesh, Boolean.TRUE);
            if (mesh.quadPattern()) {
                largest = Math.max(largest, vertexCount(mesh));
            }
        }
        dropUnused();
        if (largest > quadVertices) {
            growQuadIndices(largest);
        }
        if (!placeAll(meshes)) {
            epoch++;
            resident.clear();
            long vertexUnits = 0L;
            long shortUnits = 0L;
            long intUnits = 0L;
            for (PortalGpuMesh mesh : used.keySet()) {
                vertexUnits += vertexCount(mesh);
                if (!mesh.quadPattern()) {
                    if (mesh.indexType() == IndexType.SHORT) {
                        shortUnits += mesh.indexCount();
                    } else {
                        intUnits += mesh.indexCount();
                    }
                }
            }
            vertices.reset(vertexUnits);
            shortIndices.reset(shortUnits);
            intIndices.reset(intUnits);
            if (!placeAll(meshes)) {
                throw new IllegalStateException(label + " could not place the meshes of one frame after growing");
            }
        }
    }

    /**
     * Changes whenever placements of meshes that stayed resident may have moved or an index buffer was replaced, so
     * commands written against earlier placements must be written again.
     */
    int epoch() {
        return epoch;
    }

    Placement placement(PortalGpuMesh mesh) {
        Placement placement = resident.get(mesh);
        if (placement == null) {
            throw new IllegalStateException(label + " has no placement for a mesh this frame did not require");
        }
        return placement;
    }

    GpuBuffer vertexBuffer() {
        return vertices.buffer;
    }

    /** The short index arena, null while no resident mesh has short indices. */
    GpuBuffer shortIndexBuffer() {
        return shortIndices.buffer;
    }

    /** The int index arena, null while no resident mesh has int indices. */
    GpuBuffer intIndexBuffer() {
        return intIndices.buffer;
    }

    /** The index buffer {@code placement} draws from. */
    GpuBuffer indexBuffer(Placement placement) {
        if (placement.quad()) {
            return quadIndices;
        }
        return placement.indexType() == IndexType.SHORT ? shortIndices.buffer : intIndices.buffer;
    }

    @Override
    public void close() {
        resident.clear();
        used.clear();
        vertices.close();
        shortIndices.close();
        intIndices.close();
        if (quadIndices != null) {
            quadIndices.close();
            quadIndices = null;
        }
        quadVertices = 0;
    }

    private int vertexCount(PortalGpuMesh mesh) {
        return Math.toIntExact(mesh.vertexBuffer().size() / stride);
    }

    private void dropUnused() {
        for (Iterator<Map.Entry<PortalGpuMesh, Placement>> entries = resident.entrySet().iterator(); entries.hasNext();) {
            Map.Entry<PortalGpuMesh, Placement> entry = entries.next();
            if (!used.containsKey(entry.getKey())) {
                release(entry.getValue());
                entries.remove();
            }
        }
    }

    private void release(Placement placement) {
        vertices.allocator.free(placement.baseVertex(), placement.vertexCount());
        if (!placement.quad()) {
            Region indices = placement.indexType() == IndexType.SHORT ? shortIndices : intIndices;
            indices.allocator.free(placement.firstIndex(), placement.indexCount());
        }
    }

    private boolean placeAll(List<PortalGpuMesh> meshes) {
        CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
        for (PortalGpuMesh mesh : meshes) {
            Placement current = resident.get(mesh);
            boolean quad = mesh.quadPattern();
            if (current != null && current.quad() == quad && current.sortRevision() == mesh.sortRevision()) {
                continue;
            }
            if (current != null && !quad && !current.quad() && current.indexType() == mesh.indexType()
                && current.indexCount() == mesh.indexCount()) {
                Region indices = mesh.indexType() == IndexType.SHORT ? shortIndices : intIndices;
                indices.copy(encoder, mesh.indexBuffer(), current.firstIndex(), mesh.indexCount());
                resident.put(mesh, new Placement(current.baseVertex(), current.vertexCount(), current.firstIndex(), current.indexCount(),
                    current.indexType(), false, mesh.sortRevision()));
                continue;
            }
            if (current != null) {
                release(current);
                resident.remove(mesh);
            }
            int vertexCount = vertexCount(mesh);
            long baseVertex = vertices.allocator.allocate(vertexCount, 1L);
            if (baseVertex < 0L) {
                return false;
            }
            long firstIndex = 0L;
            if (!quad) {
                Region indices = mesh.indexType() == IndexType.SHORT ? shortIndices : intIndices;
                firstIndex = indices.allocator.allocate(mesh.indexCount(), 1L);
                if (firstIndex < 0L) {
                    vertices.allocator.free(baseVertex, vertexCount);
                    return false;
                }
                indices.copy(encoder, mesh.indexBuffer(), firstIndex, mesh.indexCount());
            }
            vertices.copy(encoder, mesh.vertexBuffer(), baseVertex, vertexCount);
            resident.put(mesh, new Placement(Math.toIntExact(baseVertex), vertexCount, Math.toIntExact(firstIndex), mesh.indexCount(),
                quad ? IndexType.INT : mesh.indexType(), quad, mesh.sortRevision()));
        }
        return true;
    }

    private void growQuadIndices(int needed) {
        int grown = Math.max(needed, quadVertices * 2);
        grown += (4 - grown % 4) % 4;
        int quads = grown / 4;
        ByteBuffer pattern = MemoryUtil.memAlloc(Math.multiplyExact(quads, 6 * Integer.BYTES));
        try {
            for (int quad = 0; quad < quads; quad++) {
                int vertex = quad * 4;
                pattern.putInt(vertex).putInt(vertex + 1).putInt(vertex + 2).putInt(vertex + 2).putInt(vertex + 3).putInt(vertex);
            }
            pattern.flip();
            if (quadIndices != null) {
                quadIndices.close();
            }
            quadIndices = RenderSystem.getDevice().createBuffer(() -> label + " quad indices", GpuBuffer.USAGE_INDEX, pattern);
            quadVertices = grown;
            epoch++;
        } finally {
            MemoryUtil.memFree(pattern);
        }
    }

    /**
     * Where one mesh sits: its first vertex and vertex count in the vertex buffer, and its first index and index count in
     * the index buffer it draws from (the shared quad pattern starts at index 0 for every mesh).
     */
    record Placement(int baseVertex, int vertexCount, int firstIndex, int indexCount, IndexType indexType, boolean quad, int sortRevision) {
    }

    /** One growable buffer measured in units of {@code unitBytes}, with the ranges in use. */
    private static final class Region implements AutoCloseable {
        private final String label;
        private final int usage;
        private final int unitBytes;
        private RangeAllocator allocator = new RangeAllocator(0L);
        private GpuBuffer buffer;

        private Region(String label, int usage, int unitBytes) {
            this.label = label;
            this.usage = usage;
            this.unitBytes = unitBytes;
        }

        /** Forgets every range and makes room for at least {@code units}, doubling past the current size. */
        private void reset(long units) {
            long capacity = RangeAllocator.grown(allocator.capacity(), units);
            if (buffer == null || capacity != allocator.capacity()) {
                if (buffer != null) {
                    buffer.close();
                }
                buffer = capacity == 0L ? null : RenderSystem.getDevice().createBuffer(() -> label, usage, capacity * unitBytes);
            }
            allocator = new RangeAllocator(capacity);
        }

        private void copy(CommandEncoder encoder, GpuBuffer source, long offset, int units) {
            long bytes = (long) units * unitBytes;
            if (bytes == 0L) {
                return;
            }
            encoder.copyToBuffer(source.slice(0L, bytes), buffer.slice(offset * unitBytes, bytes));
        }

        @Override
        public void close() {
            if (buffer != null) {
                buffer.close();
                buffer = null;
            }
            allocator = new RangeAllocator(0L);
        }
    }
}
