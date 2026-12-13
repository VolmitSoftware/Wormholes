package art.arcane.wormholes.modded.client.render.metal;

import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;

/**
 * The destination a portal view is being lit for while Metal Shaders' dims module runs for it: the biome at the view's
 * camera and the destination's clock. Render thread only; null outside such a run.
 */
public final class MetalDestinationLevel {
    private static Holder<Biome> biome;
    private static long clockTime;
    private static boolean asked;

    private MetalDestinationLevel() {
    }

    /** The destination's biome while a view into it is lit, else null; records that the dims module asked. */
    public static Holder<Biome> biome() {
        if (biome != null) {
            asked = true;
        }
        return biome;
    }

    /** The destination's clock while a view into it is lit. */
    public static long clockTime() {
        return clockTime;
    }

    static void enter(Holder<Biome> destinationBiome, long destinationClock) {
        biome = destinationBiome;
        clockTime = destinationClock;
        asked = false;
    }

    /** Leaves the run; whether the dims module asked for the biome during it. */
    static boolean exit() {
        biome = null;
        boolean answered = asked;
        asked = false;
        return answered;
    }
}
