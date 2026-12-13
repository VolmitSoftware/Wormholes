package art.arcane.wormholes.clientgametest;

import art.arcane.optics.frame.Similarity;
import art.arcane.optics.math.Vec3d;
import art.arcane.wormholes.modded.client.ClientRenderAccess;
import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.client.render.stencil.PortalSurface;
import art.arcane.wormholes.modded.client.render.stencil.PortalView;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

/** Where points of a view's destination appear on screen through the view's aperture. Render thread only. */
final class ViewGeometry {
    private static final double APERTURE_MARGIN = 0.12D;
    private static final double FRAME_HALF_DEPTH = 0.5D;
    private static final double EDGE_MARGIN = 0.03D;

    private ViewGeometry() {
    }

    /** A view's source aperture and the transform from its source to its destination. */
    record Mapping(Similarity toDestination, PortalSurface surface) {
        static Mapping of(PortalView view) {
            return new Mapping(view.toDestination(), view.surface());
        }

        /** The same opening seen from the destination side, looking back into this mapping's source. */
        Mapping reverse() {
            return new Mapping(toDestination.inverse(), surface.through(toDestination));
        }

        Vec3 destination(Vec3 source) {
            Vec3d mapped = toDestination.point(new Vec3d(source.x, source.y, source.z));
            return new Vec3(mapped.x(), mapped.y(), mapped.z());
        }

        Vec3 source(Vec3 destination) {
            Vec3d mapped = toDestination.inverse().point(new Vec3d(destination.x, destination.y, destination.z));
            return new Vec3(mapped.x(), mapped.y(), mapped.z());
        }
    }

    static Vec3 eye(Minecraft minecraft) {
        return ClientRenderAccess.mainCamera(minecraft).position();
    }

    /** The armed view drawn from the current level into {@code destination} whose source plane is nearest {@code near}. */
    static PortalView view(Minecraft minecraft, String destination, Vec3 near) {
        WormholesClient wormholes = WormholesClient.instance();
        if (wormholes == null || minecraft.level == null) {
            return null;
        }
        PortalView nearest = null;
        double best = Double.MAX_VALUE;
        for (PortalView view : wormholes.portalViews().current()) {
            if (view.source() != minecraft.level || view.kind() != PortalView.Kind.ARM
                || !view.destination().dimension().identifier().toString().equals(destination)) {
                continue;
            }
            Vec3d plane = view.surface().planePoint();
            double distance = near == null ? 0.0D : new Vec3(plane.x(), plane.y(), plane.z()).distanceToSqr(near);
            if (distance < best) {
                best = distance;
                nearest = view;
            }
        }
        return nearest;
    }

    /**
     * The source-space point that shows {@code destination} through the mapping's aperture, or null when the line of
     * sight from {@code eye} does not pass through the aperture, at least {@link #APERTURE_MARGIN} inside its edge.
     */
    static Vec3 through(Mapping mapping, Vec3 eye, Vec3 destination) {
        Vec3 mapped = mapping.source(destination);
        PortalSurface surface = mapping.surface();
        Vec3d start = new Vec3d(eye.x, eye.y, eye.z);
        Vec3d end = new Vec3d(mapped.x, mapped.y, mapped.z);
        double near = surface.signedDistance(start);
        double far = surface.signedDistance(end);
        if (near == 0.0D || Math.signum(near) == Math.signum(far)) {
            return null;
        }
        double fraction = near / (near - far);
        Vec3d hit = start.add(end.subtract(start).multiply(fraction));
        Vec3d normal = surface.servedNormal();
        Vec3d first = Math.abs(normal.y()) > 0.9D ? new Vec3d(1.0D, 0.0D, 0.0D) : new Vec3d(0.0D, 1.0D, 0.0D);
        Vec3d second = new Vec3d(normal.y() * first.z() - normal.z() * first.y(), normal.z() * first.x() - normal.x() * first.z(),
            normal.x() * first.y() - normal.y() * first.x());
        for (int corner = 0; corner < 5; corner++) {
            double a = corner == 1 ? APERTURE_MARGIN : corner == 2 ? -APERTURE_MARGIN : 0.0D;
            double b = corner == 3 ? APERTURE_MARGIN : corner == 4 ? -APERTURE_MARGIN : 0.0D;
            if (!surface.contains(hit.add(first.multiply(a)).add(second.multiply(b)))) {
                return null;
            }
        }
        return mapped;
    }

    /**
     * Whether the line of sight from {@code eye} to {@code source}, a point {@link #through} returned, passes the aperture
     * and the half block behind it without meeting a solid block of the camera's own level: a frame a block thick hides
     * what lies behind its inner sides from a camera close to it at a steep angle, on both sides of the aperture plane.
     * The line is also tested shifted {@link #EDGE_MARGIN} to each side, so a sample whose pixel may round onto a frame
     * edge is left out.
     */
    static boolean unobstructed(Minecraft minecraft, Mapping mapping, Vec3 eye, Vec3 source) {
        PortalSurface surface = mapping.surface();
        double near = surface.signedDistance(new Vec3d(eye.x, eye.y, eye.z));
        double far = surface.signedDistance(new Vec3d(source.x, source.y, source.z));
        Vec3 direction = source.subtract(eye);
        Vec3 aperture = eye.add(direction.scale(near / (near - far)));
        Vec3 normal = normal(surface);
        Vec3 behind = aperture.add(direction.normalize().scale(FRAME_HALF_DEPTH / Math.abs(direction.normalize().dot(normal))));
        Vec3 first = Math.abs(normal.y) > 0.9D ? new Vec3(1.0D, 0.0D, 0.0D) : new Vec3(0.0D, 1.0D, 0.0D);
        Vec3 second = normal.cross(first);
        for (int side = 0; side < 5; side++) {
            Vec3 shift = side == 1 ? first.scale(EDGE_MARGIN) : side == 2 ? first.scale(-EDGE_MARGIN)
                : side == 3 ? second.scale(EDGE_MARGIN) : side == 4 ? second.scale(-EDGE_MARGIN) : Vec3.ZERO;
            if (minecraft.level.clip(new ClipContext(eye, behind.add(shift), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE,
                CollisionContext.empty())).getType() == HitResult.Type.BLOCK) {
                return false;
            }
        }
        return true;
    }

    private static Vec3 normal(PortalSurface surface) {
        Vec3d normal = surface.servedNormal();
        return new Vec3(normal.x(), normal.y(), normal.z());
    }

    /** The pixel {@code point} lands on, or null off screen or behind the camera. */
    static int[] screen(Minecraft minecraft, Vec3 point) {
        return FramebufferProbe.screen(minecraft, point);
    }
}
