package art.arcane.wormholes.modded.client.render.dh;

import art.arcane.wormholes.modded.client.render.stencil.ClipShaderTransformation;

/** Both Distant Horizons shader loaders and Iris/Oculus need the same two clip distances. */
public final class DhClipTransformation {
    static final String NEAR_PLANE = "WormholesDhNearPlane";

    private DhClipTransformation() {
    }

    public static String transform(String path, String source) {
        return path.endsWith(".vert") ? vertex(source) : source;
    }

    public static String vertex(String source) {
        return source == null ? null : ClipShaderTransformation.vertex("dh", source, NEAR_PLANE).orElse(source);
    }
}
