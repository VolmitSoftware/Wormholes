package art.arcane.wormholes.modded.client.render;

import net.minecraft.util.ARGB;
import net.minecraft.world.level.CardinalLighting;

import java.util.Arrays;
import java.util.Objects;

public final class PortalTerrainLighting implements AutoCloseable {
    private static final ThreadLocal<PortalTerrainMaterials.Lighting> CURRENT = new ThreadLocal<>();
    private static final ThreadLocal<short[]> OCCLUSION = ThreadLocal.withInitial(() -> new short[]{255, 255, 255, 255});
    private static final CardinalLighting UNSHADED = new CardinalLighting(1, 1, 1, 1, 1, 1);
    private final PortalTerrainMaterials.Lighting previous;

    public PortalTerrainLighting(PortalTerrainMaterials.Lighting lighting) {
        previous = CURRENT.get();
        CURRENT.set(Objects.requireNonNull(lighting, "lighting"));
    }

    public static PortalTerrainMaterials.Lighting current() {
        return CURRENT.get();
    }

    public static short ambientBrightness(int vertex, short brightness) {
        PortalTerrainMaterials.Lighting lighting = CURRENT.get();
        if (lighting == null || !lighting.separateAo()) {
            return brightness;
        }
        OCCLUSION.get()[vertex] = brightness;
        return 255;
    }

    public static int vertexColor(int color, int vertex, short brightness) {
        int shaded = ARGB.scaleRGB(color, brightness);
        short[] occlusion = OCCLUSION.get();
        short ambient = occlusion[vertex];
        if (ambient == 255) {
            return shaded;
        }
        occlusion[vertex] = 255;
        return ARGB.multiply(shaded, ARGB.color(ambient, 0xFFFFFF));
    }

    public static boolean separateAo() {
        PortalTerrainMaterials.Lighting lighting = CURRENT.get();
        return lighting != null && lighting.separateAo();
    }

    /** A renderer's per-vertex brightness as the vertex alpha over the unshaded colour, as Iris encodes separate AO. */
    public static int ambientAlpha(int color, float brightness) {
        return ARGB.color(ARGB.as8BitChannel(brightness), color);
    }

    public static float directionalBrightness(float brightness) {
        PortalTerrainMaterials.Lighting lighting = CURRENT.get();
        return lighting != null && lighting.disableDirectionalShading() ? 1 : brightness;
    }

    public static CardinalLighting cardinalLighting(CardinalLighting lighting) {
        PortalTerrainMaterials.Lighting current = CURRENT.get();
        return current != null && current.disableDirectionalShading() ? UNSHADED : lighting;
    }

    @Override
    public void close() {
        Arrays.fill(OCCLUSION.get(), (short) 255);
        if (previous == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(previous);
        }
    }
}
