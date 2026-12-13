package art.arcane.wormholes.modded.client.render;

import art.arcane.optics.render.counters.FrameCounters;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.GpuQueryPool;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.pipeline.IndexType;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import org.lwjgl.PointerBuffer;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.Collection;
import java.util.function.Supplier;

/**
 * A pass that forwards every call and counts the draws recorded into it and the CPU time its pipeline binds take, which
 * includes any pipeline compile the backend runs inside the bind. Multi and indirect draws count as one call each with no
 * element count, since their sizes live in buffers.
 */
final class CountedRenderPass implements RenderPass {
    private final RenderPass pass;
    private final FrameCounters counters;

    CountedRenderPass(RenderPass pass, FrameCounters counters) {
        this.pass = pass;
        this.counters = counters;
    }

    @Override
    public RenderPassLayout layout() {
        return pass.layout();
    }

    @Override
    public RenderPassLayout.Subpass activeSubpass() {
        return pass.activeSubpass();
    }

    @Override
    public void nextSubpass() {
        pass.nextSubpass();
    }

    @Override
    public void pushDebugGroup(Supplier<String> label) {
        pass.pushDebugGroup(label);
    }

    @Override
    public void popDebugGroup() {
        pass.popDebugGroup();
    }

    @Override
    public void writeTimestamp(GpuQueryPool pool, int index) {
        pass.writeTimestamp(pool, index);
    }

    @Override
    public void setPipeline(CompiledRenderPipeline pipeline) {
        long started = counters.now();
        pass.setPipeline(pipeline);
        counters.pipelineBind(counters.now() - started);
    }

    @Override
    public void setUniform(String name, GpuTextureView view) {
        pass.setUniform(name, view);
    }

    @Override
    public void setUniform(String name, GpuTextureView view, GpuSampler sampler) {
        pass.setUniform(name, view, sampler);
    }

    @Override
    public void setUniform(String name, GpuBuffer buffer) {
        pass.setUniform(name, buffer);
    }

    @Override
    public void setUniform(String name, GpuBufferSlice slice) {
        pass.setUniform(name, slice);
    }

    @Override
    public void pushConstants(ByteBuffer data) {
        pass.pushConstants(data);
    }

    @Override
    public void setViewport(int x, int y, int width, int height) {
        pass.setViewport(x, y, width, height);
    }

    @Override
    public void enableScissor(int x, int y, int width, int height) {
        pass.enableScissor(x, y, width, height);
    }

    @Override
    public void disableScissor() {
        pass.disableScissor();
    }

    @Override
    public void setVertexBuffer(int slot, GpuBufferSlice slice) {
        pass.setVertexBuffer(slot, slice);
    }

    @Override
    public void setIndexBuffer(GpuBuffer buffer, IndexType type) {
        pass.setIndexBuffer(buffer, type);
    }

    @Override
    public void drawIndexed(int indexCount, int instanceCount, int firstIndex, int baseVertex, int firstInstance) {
        counters.draw(indexCount, instanceCount);
        pass.drawIndexed(indexCount, instanceCount, firstIndex, baseVertex, firstInstance);
    }

    @Override
    public void multiDrawIndexed(IntBuffer counts, int first, int second, int third) {
        counters.draw(0, 1);
        pass.multiDrawIndexed(counts, first, second, third);
    }

    @Override
    public void multiDrawIndexed(PointerBuffer offsets, IntBuffer counts, IntBuffer baseVertices, int drawCount) {
        counters.draw(0, 1);
        pass.multiDrawIndexed(offsets, counts, baseVertices, drawCount);
    }

    @Override
    public void drawIndexedIndirect(GpuBufferSlice commands, int drawCount) {
        counters.draw(0, 1);
        pass.drawIndexedIndirect(commands, drawCount);
    }

    @Override
    public <T> void drawMultipleIndexed(Collection<Draw<T>> draws, Collection<String> dynamicUniforms, T context) {
        for (Draw<T> draw : draws) {
            counters.draw(draw.indexCount(), 1);
        }
        pass.drawMultipleIndexed(draws, dynamicUniforms, context);
    }

    @Override
    public void draw(int vertexCount, int instanceCount, int firstVertex, int firstInstance) {
        counters.draw(vertexCount, instanceCount);
        pass.draw(vertexCount, instanceCount, firstVertex, firstInstance);
    }

    @Override
    public void multiDraw(IntBuffer counts, int first, int second, int third) {
        counters.draw(0, 1);
        pass.multiDraw(counts, first, second, third);
    }

    @Override
    public void multiDraw(IntBuffer firsts, IntBuffer counts, int drawCount) {
        counters.draw(0, 1);
        pass.multiDraw(firsts, counts, drawCount);
    }

    @Override
    public void drawIndirect(GpuBufferSlice commands, int drawCount) {
        counters.draw(0, 1);
        pass.drawIndirect(commands, drawCount);
    }

    @Override
    public void close() {
        pass.close();
    }
}
