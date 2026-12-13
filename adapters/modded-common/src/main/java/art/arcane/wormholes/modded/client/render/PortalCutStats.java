package art.arcane.wormholes.modded.client.render;

/**
 * Running counts of cut cap work since the client started: cap meshes built, and cap sections with geometry queued for a
 * frame's draws, streamed or stencil. Render thread only.
 */
public final class PortalCutStats {
    private static long builds;
    private static long queued;

    private PortalCutStats() {
    }

    static void built() {
        builds++;
    }

    static void queued(int sections) {
        queued += sections;
    }

    public static long builds() {
        return builds;
    }

    public static long queued() {
        return queued;
    }
}
