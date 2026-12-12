package art.arcane.wormholes.clientgametest;

import art.arcane.wormholes.modded.client.render.ClientPortalRenderer;

/** What the last prepared frame did with a portal's style. Render thread only. */
final class StyleTap {
    private StyleTap() {
    }

    static boolean supported() {
        return true;
    }

    static Proof proof(int portalKey) {
        ClientPortalRenderer.StyleProof proof = ClientPortalRenderer.instance().styleProof(portalKey);
        return proof == null ? null : new Proof(proof.planned(), proof.surfaceDrawn(), proof.captures(), proof.weight(), proof.capturedNanos(),
            proof.previousNanos());
    }

    record Proof(boolean planned, boolean surfaceDrawn, long captures, float weight, long capturedNanos, long previousNanos) {
    }
}
