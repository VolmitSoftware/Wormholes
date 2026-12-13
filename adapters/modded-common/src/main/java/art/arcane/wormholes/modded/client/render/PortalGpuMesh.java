package art.arcane.wormholes.modded.client.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexSorting;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.IndexType;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;

public final class PortalGpuMesh implements AutoCloseable {
    private final GpuBuffer vertices;
    private final GpuBuffer indices;
    private final IndexType indexType;
    private final int indexCount;
    private final MeshData.SortState sorting;
    private final TranslucentResort resort = new TranslucentResort();
    private int sortRevision;
    private final boolean quadPattern;

    PortalGpuMesh(MeshData mesh, MeshData.SortState sorting) {
        vertices = RenderSystem.getDevice().createBuffer(() -> "Portal vertices", GpuBuffer.USAGE_VERTEX | GpuBuffer.USAGE_COPY_SRC, mesh.vertexBuffer());
        indexCount = mesh.drawState().indexCount();
        this.sorting = sorting;
        indexType = mesh.drawState().indexType();
        quadPattern = mesh.indexBuffer() == null;
        try {
            if (mesh.indexBuffer() != null) {
                indices = uploadIndices(mesh.indexBuffer());
            } else {
                ByteBuffer sequential = MemoryUtil.memAlloc(indexCount * indexType.bytes);
                try {
                    for (int vertex = 0; vertex < mesh.drawState().vertexCount(); vertex += 4) {
                        putIndex(sequential, vertex);
                        putIndex(sequential, vertex + 1);
                        putIndex(sequential, vertex + 2);
                        putIndex(sequential, vertex + 2);
                        putIndex(sequential, vertex + 3);
                        putIndex(sequential, vertex);
                    }
                    sequential.flip();
                    indices = uploadIndices(sequential);
                } finally {
                    MemoryUtil.memFree(sequential);
                }
            }
        } catch (RuntimeException | Error failure) {
            vertices.close();
            throw failure;
        }
    }

    PortalGpuMesh(ByteBuffer vertexData, ByteBuffer indexData, IndexType indexType, int indexCount) {
        vertices = RenderSystem.getDevice().createBuffer(() -> "Portal vertices", GpuBuffer.USAGE_VERTEX | GpuBuffer.USAGE_COPY_SRC, vertexData);
        this.indexCount = indexCount;
        this.indexType = indexType;
        sorting = null;
        quadPattern = false;
        try {
            indices = uploadIndices(indexData);
        } catch (RuntimeException | Error failure) {
            vertices.close();
            throw failure;
        }
    }

    private static GpuBuffer uploadIndices(ByteBuffer data) {
        return RenderSystem.getDevice().createBuffer(() -> "Portal indices", GpuBuffer.USAGE_INDEX | GpuBuffer.USAGE_COPY_DST | GpuBuffer.USAGE_COPY_SRC, data);
    }

    private void putIndex(ByteBuffer data, int index) {
        if (indexType == IndexType.SHORT) {
            data.putShort((short) index);
        } else {
            data.putInt(index);
        }
    }

    long bytes() {
        return vertices.size() + indices.size();
    }

    /** Sorts the faces back to front for the camera at this position relative to the section, when {@link TranslucentResort} says it is due. */
    void sort(ByteBufferBuilder builder, float x, float y, float z) {
        if (sorting == null || !resort.due(x, y, z)) {
            return;
        }
        try (ByteBufferBuilder.Result sorted = sorting.buildSortedIndexBuffer(builder, VertexSorting.byDistance(x, y, z))) {
            RenderSystem.getDevice().createCommandEncoder().writeToBuffer(indices.slice(), sorted.byteBuffer());
        } finally {
            builder.clear();
        }
        sortRevision++;
    }

    GpuBuffer vertexBuffer() {
        return vertices;
    }

    GpuBuffer indexBuffer() {
        return indices;
    }

    IndexType indexType() {
        return indexType;
    }

    int indexCount() {
        return indexCount;
    }

    /** Whether the index buffer still holds the sequential quad pattern: built without indices and never sorted. */
    boolean quadPattern() {
        return quadPattern && sortRevision == 0;
    }

    /** Counts the sorts that rewrote the index buffer, so a copy of it can tell it is stale. */
    int sortRevision() {
        return sortRevision;
    }

    public void draw(RenderPass pass) {
        pass.setVertexBuffer(0, vertices.slice());
        pass.setIndexBuffer(indices, indexType);
        pass.drawIndexed(indexCount, 1, 0, 0, 0);
    }

    @Override
    public void close() {
        vertices.close();
        indices.close();
    }
}
