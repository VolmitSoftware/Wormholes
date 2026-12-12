package art.arcane.wormholes.modded.client.render;

import art.arcane.optics.aperture.ApertureCoating;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;

/** The Coating uniform block of each coating in use: colour, then opacity, sheen and whether the aperture is a mirror. */
public final class CoatingUniforms {
    private static final int BYTES = 32;
    private static final int MAX_BUFFERS = 64;
    private static final Map<Key, GpuBuffer> BUFFERS = new HashMap<>();

    private CoatingUniforms() {
    }

    public static GpuBuffer buffer(ApertureCoating coating, boolean mirror) {
        Key key = new Key(coating, mirror);
        GpuBuffer buffer = BUFFERS.get(key);
        if (buffer != null) {
            return buffer;
        }
        int rgb = coating.rgb();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            ByteBuffer data = stack.malloc(BYTES);
            data.putFloat(((rgb >> 16) & 0xFF) / 255.0F).putFloat(((rgb >> 8) & 0xFF) / 255.0F).putFloat((rgb & 0xFF) / 255.0F).putFloat(1.0F);
            data.putFloat(coating.opacity()).putFloat(coating.sheen()).putFloat(mirror ? 1.0F : 0.0F).putFloat(0.0F).flip();
            buffer = RenderSystem.getDevice().createBuffer(() -> "Wormholes aperture coating", GpuBuffer.USAGE_UNIFORM, data);
        }
        BUFFERS.put(key, buffer);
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

    private record Key(ApertureCoating coating, boolean mirror) {
    }
}
