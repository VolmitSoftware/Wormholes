package art.arcane.wormholes.modded.client.render.iris;

import art.arcane.wormholes.modded.client.render.WormholesRenderers;
import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.logging.LogUtils;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import io.github.douira.glsl_transformer.ast.transform.TransformationException;
import io.github.douira.glsl_transformer.parser.ParsingException;
import net.irisshaders.iris.pipeline.programs.ShaderKey;
import net.irisshaders.iris.pipeline.transform.PatchShaderType;
import org.joml.Matrix4fc;
import org.joml.Vector3fc;
import org.joml.Vector4f;
import org.joml.Vector4fc;
import org.lwjgl.system.MemoryStack;
import org.slf4j.Logger;

import java.nio.ByteBuffer;
import java.util.Map;
import java.util.function.Supplier;

/**
 * The aperture clip of pack-view programs on a device without clip distances. Only the programs of pipelines built inside
 * {@link #constructing} carry it (the destination dimension pipelines); the game's own pipeline is never transformed. A
 * clipped program discards the fragments on the far side of the plane set here, in the space its model-view places
 * vertices in; with no plane set it discards nothing. Render thread only.
 */
public final class IrisApertureClip {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int UNIFORM_SIZE = 16;
    private static final int CASTER_SIZE = 128;
    private static final String SKY_PREFIX = "sky_";
    private static final Vector4fc OPEN = new Vector4f(0.0F);
    private static int constructions;
    private static long clippedPrograms;
    private static long unclippedPrograms;
    private static GpuBufferSlice plane;
    private static GpuBufferSlice caster;

    private IrisApertureClip() {
    }

    public static <T> T constructing(Supplier<T> construction) {
        constructions++;
        try {
            return construction.get();
        } finally {
            constructions--;
        }
    }

    /** Whether the pipeline being constructed now gets clipped programs. */
    public static boolean constructingClipped() {
        return constructions > 0 && !WormholesRenderers.device().shaderClipPlanes();
    }

    /**
     * The program's sources with the aperture clip, or null where the program draws unclipped: a shadow program clips only
     * the cut-away part of capped blocks ({@link IrisClipTransformation#transformApertureCaster}).
     */
    public static Map<PatchShaderType, String> transform(String name, ShaderKey key, Map<PatchShaderType, String> sources) {
        if (name != null && name.startsWith(SKY_PREFIX) && !key.isShadow()) {
            return null;
        }
        try {
            Map<PatchShaderType, String> clipped = key.isShadow() ? IrisClipTransformation.transformApertureCaster(sources)
                : IrisClipTransformation.transformAperture(sources);
            clippedPrograms++;
            return clipped;
        } catch (IllegalArgumentException | IllegalStateException | ParsingException | TransformationException failure) {
            unclippedPrograms++;
            LOGGER.warn("Pack views draw shader program {} without the aperture clip", name, failure);
            return null;
        }
    }

    /** Sets the plane clipped world programs measure their model-view position against; null opens it. */
    public static void plane(Vector4fc value) {
        plane = upload(value == null ? OPEN : value);
    }

    /**
     * Sets what clipped shadow programs leave out: {@code cells} maps their model-view space to the view's content space, in
     * which {@code keep} is the kept side of the view's plane and {@code cut} the plane through the capped blocks, whose
     * centres lie from {@code min} to {@code max}; {@code reach} is how far a block's centre may lie from the cut plane with
     * the plane still passing through the block.
     */
    public static void caster(Matrix4fc cells, Vector4fc keep, Vector4fc cut, Vector3fc min, Vector3fc max, float reach) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            ByteBuffer data = Std140Builder.onStack(stack, CASTER_SIZE).putMat4f(cells).putVec4(keep).putVec4(cut)
                .putVec4(min.x(), min.y(), min.z(), reach).putVec4(max.x(), max.y(), max.z(), 0.0F).get();
            caster = upload(data);
        }
    }

    public static Diagnostics diagnostics() {
        return new Diagnostics(clippedPrograms, unclippedPrograms);
    }

    public static void clear() {
        plane = null;
        caster = null;
    }

    /** The slice a clipped program's draw binds; it lives for the frame it was uploaded in. */
    public static GpuBufferSlice binding(boolean shadow) {
        if (shadow) {
            return caster == null ? uploadZeros(CASTER_SIZE) : caster;
        }
        return plane == null ? upload(OPEN) : plane;
    }

    private static GpuBufferSlice upload(Vector4fc value) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            return upload(Std140Builder.onStack(stack, UNIFORM_SIZE).putVec4(value).get());
        }
    }

    private static GpuBufferSlice uploadZeros(int size) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            return upload(stack.calloc(size));
        }
    }

    private static GpuBufferSlice upload(ByteBuffer data) {
        return RenderSystem.getDevice().createCommandEncoder().transientMemory().uploadGpu(data,
            RenderSystem.getDevice().getDeviceInfo().limits().minUniformOffsetAlignment(), GpuBuffer.USAGE_UNIFORM);
    }

    public record Diagnostics(long clippedPrograms, long unclippedPrograms) {
    }
}
