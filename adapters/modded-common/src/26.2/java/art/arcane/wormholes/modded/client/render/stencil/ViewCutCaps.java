package art.arcane.wormholes.modded.client.render.stencil;

/** The faces that close blocks cut by the plane of an opening. This version leaves the cuts open. */
public final class ViewCutCaps {
    private ViewCutCaps() {
    }

    public static boolean present(PortalLayer layer) {
        return false;
    }

    static void clear() {
    }
}
