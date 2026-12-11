package art.arcane.wormholes.modded.client.render;

import art.arcane.optics.aperture.MirrorCoating;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;

/** The Coating uniform block of each coating in use: base colour, then reflectance and Fresnel weight. */
public final class MirrorCoatingUniforms {
    private static final int BYTES = 32;
    private static final int MAX_BUFFERS = 64;
    private static final Map<MirrorCoating, GpuBuffer> BUFFERS = new HashMap<>();

    private MirrorCoatingUniforms() {
    }

    public static GpuBuffer buffer(MirrorCoating coating) {
        GpuBuffer buffer = BUFFERS.get(coating);
        if (buffer != null) {
            return buffer;
        }
        int rgb = coating.baseRgb();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            ByteBuffer data = stack.malloc(BYTES);
            data.putFloat(((rgb >> 16) & 0xFF) / 255.0F).putFloat(((rgb >> 8) & 0xFF) / 255.0F).putFloat((rgb & 0xFF) / 255.0F).putFloat(1.0F);
            data.putFloat(coating.reflectance()).putFloat(coating.fresnel()).putFloat(0.0F).putFloat(0.0F).flip();
            buffer = RenderSystem.getDevice().createBuffer(() -> "Wormholes mirror coating", GpuBuffer.USAGE_UNIFORM, data);
        }
        BUFFERS.put(coating, buffer);
        return buffer;
    }

    /**
     * Drops every buffer once more than {@link #MAX_BUFFERS} coatings are kept. Only called before a frame's first draw, so
     * no buffer a pass of the same frame bound is closed.
     */
    public static void beginFrame() {
        if (BUFFERS.size() > MAX_BUFFERS) {
            clear();
        }
    }

    public static void clear() {
        for (GpuBuffer buffer : BUFFERS.values()) {
            buffer.close();
        }
        BUFFERS.clear();
    }
}
