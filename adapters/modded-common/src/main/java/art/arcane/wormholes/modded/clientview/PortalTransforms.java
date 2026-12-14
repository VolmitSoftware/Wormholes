package art.arcane.wormholes.modded.clientview;

import art.arcane.optics.transform.Affine;
import art.arcane.optics.stream.ViewStreamMessage.PortalAffine;
import art.arcane.wormholes.modded.MinecraftPortal;
import art.arcane.wormholes.modded.MinecraftPortalRegistry;

/** Both endpoints matter, even for a viewer looking through the stationary end of a link. */
final class PortalTransforms {
    private PortalTransforms() {}

    static MinecraftPortal destination(MinecraftClientViewPeer peer, MinecraftPortal portal) {
        return portal == null || portal.isMirrorMode() || peer.portals() == null ? null : peer.portals().projectionDestination(portal);
    }

    static boolean moved(MinecraftPortal source, MinecraftPortal destination) {
        return source != null && (source.hasPose() || destination != null && destination.hasPose());
    }

    static PortalAffine sceneSample(MinecraftPortal source, MinecraftPortal destination, int key, long tick) {
        // An unlinked opening still has particles, but no crossing or destination scene.
        if (source != null && source.hasPose() && destination == null && !source.isMirrorMode()) {
            return new PortalAffine(key, tick, source.pose().affine(), Affine.IDENTITY, source.getApertureShape());
        }
        return sample(source, destination, key, tick);
    }

    static PortalAffine sample(MinecraftPortal source, MinecraftPortal destination, int key, long tick) {
        if (!moved(source, destination) || destination == null && !source.isMirrorMode()) {
            return null;
        }
        return new PortalAffine(key, tick, source.pose().affine(),
            MinecraftPortalRegistry.affineToward(source, destination), source.getApertureShape());
    }
}
