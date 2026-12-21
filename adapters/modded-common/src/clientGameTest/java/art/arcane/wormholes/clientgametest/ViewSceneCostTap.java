package art.arcane.wormholes.clientgametest;

import java.util.List;

/** GPU and CPU time of placing views in a shader pack's scene and of the post-final composite. Minecraft 26.4.1 only. */
public final class ViewSceneCostTap {
    private ViewSceneCostTap() {
    }

    public static void start() {
        throw new UnsupportedOperationException("view scene cost exists on Minecraft 26.4.1 only");
    }

    public static void stop() {
        throw new UnsupportedOperationException("view scene cost exists on Minecraft 26.4.1 only");
    }

    public static List<long[]> samples() {
        throw new UnsupportedOperationException("view scene cost exists on Minecraft 26.4.1 only");
    }
}
