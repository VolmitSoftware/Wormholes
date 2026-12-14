package art.arcane.wormholes.modded.client;

import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.stream.ViewStreamLimits;

/** Walk from the root camera through the parent views, leaving the last aperture to MeshFrustum. */
final class ClientMeshEye {
    private ClientMeshEye() {}

    static Vec3d source(ClientViewSession session, ClientPortal portal, Vec3d eye, String world) {
        return source(session, portal, eye, world, ViewStreamLimits.MAX_GEOMETRY_DEPTH);
    }

    private static Vec3d source(ClientViewSession session, ClientPortal portal, Vec3d eye, String world, int remaining) {
        int parent = portal.geometry().parentPortalKey();
        if (parent == 0) {
            String sourceWorld = session.rootSourceWorld(portal.portalKey());
            return sourceWorld == null || sourceWorld.equals(world) ? eye : returnEye(session, portal, eye, world);
        }
        if (remaining == 0) {
            return null;
        }
        ClientPortal ancestor = session.portal(parent);
        var environment = session.environment(parent);
        if (ancestor == null || environment == null) {
            return null;
        }
        Vec3d from = source(session, ancestor, eye, world, remaining - 1);
        if (from == null) {
            return null;
        }
        var pose = session.affine(parent);
        return pose != null ? pose.sourceToDestination().point(from)
            : environment.transform().inverse().point(scale(ancestor.geometry(), from, 1.0 / environment.scale()));
    }

    /** The return view lives in the world just left. Carry the eye back and keep it on the served side. */
    private static Vec3d returnEye(ClientViewSession session, ClientPortal root, Vec3d eye, String world) {
        var environment = session.environment(root.portalKey());
        if (environment == null || !world.equals(environment.world().dimensionKey())) {
            return null;
        }
        var geometry = root.geometry();
        var pose = session.affine(root.portalKey());
        if (pose == null) {
            return viewingSide(geometry, scale(geometry, environment.transform().point(eye), environment.scale()));
        }
        var placement = root.templateToSource(pose);
        Vec3d sourceEye = pose.sourceToDestination().inverse().point(eye);
        return placement.point(viewingSide(geometry, placement.inverse().point(sourceEye)));
    }

    private static Vec3d scale(ApertureDescriptor geometry, Vec3d point, double factor) {
        return factor == 1 ? point : geometry.planeCenter().lerp(point, factor);
    }

    private static Vec3d viewingSide(ApertureDescriptor geometry, Vec3d eye) {
        double distance = geometry.signedDistance(eye.x(), eye.y(), eye.z());
        double placed = Math.max(Math.abs(distance), 1.0E-3);
        double shift = (geometry.frontSide() ? placed : -placed) - distance;
        return eye.add(geometry.facingDirection().toVector().multiply(shift));
    }
}
