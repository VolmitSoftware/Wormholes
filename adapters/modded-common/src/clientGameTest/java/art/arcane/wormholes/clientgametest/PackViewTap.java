package art.arcane.wormholes.clientgametest;

import net.minecraft.world.level.block.state.BlockState;

/** Pack-shaded portal views through destination dimension pipelines, switched on from client tests. Minecraft 26.4.1 only. */
public final class PackViewTap {
    private PackViewTap() {
    }

    static boolean supported() {
        return false;
    }

    static void enable(boolean on) {
        throw new UnsupportedOperationException("pack-shaded views exist on Minecraft 26.4.1 only");
    }

    static String diagnostics() {
        throw new UnsupportedOperationException("pack-shaded views exist on Minecraft 26.4.1 only");
    }

    static String frame() {
        throw new UnsupportedOperationException("pack-shaded views exist on Minecraft 26.4.1 only");
    }

    static BlockState wall() {
        throw new UnsupportedOperationException("pack-shaded views exist on Minecraft 26.4.1 only");
    }
}
