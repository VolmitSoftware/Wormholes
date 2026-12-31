package art.arcane.wormholes.modded.client.render.sodium;

import net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer;
import net.caffeinemc.mods.sodium.client.render.viewport.Viewport;
import org.joml.Vector3d;

final class SodiumArrivalPrograms {
    private SodiumArrivalPrograms() {
    }

    /** Only Sodium for 26.4 has pipelines to compile before the first frame draws them. */
    static boolean ready(SodiumWorldRenderer sodium, Viewport arriving, Vector3d origin, float distance) {
        return true;
    }
}
