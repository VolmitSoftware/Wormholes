package art.arcane.wormholes.network.view;

import art.arcane.optics.math.Box;
import art.arcane.optics.math.Vec3d;
import art.arcane.wormholes.portal.ILocalPortal;

import org.bukkit.Location;
import org.bukkit.World;

import java.util.UUID;

/** Where a view session looks: a portal's own aperture, or that aperture moved to another spot. */
record ViewAnchorSource(UUID id, ILocalPortal portal, World world, Box area, Vec3d origin) {
    static ViewAnchorSource portal(ILocalPortal portal) {
        return new ViewAnchorSource(portal.getId(), portal, portal.getStructure().getWorld(),
            portal.getStructure().getArea(), portal.getOrigin());
    }

    /** The portal's aperture shifted by whole blocks so its base sits at the given feet position. */
    static ViewAnchorSource shifted(UUID id, ILocalPortal portal, Location feet) {
        Box area = portal.getStructure().getArea();
        Vec3d origin = portal.getOrigin();
        int dx = feet.getBlockX() - (int) Math.floor(origin.x());
        int dy = feet.getBlockY() - (int) Math.floor(Math.min(area.getYa(), area.getYb()));
        int dz = feet.getBlockZ() - (int) Math.floor(origin.z());
        Vec3d moved = new Vec3d(origin.x() + dx, origin.y() + dy, origin.z() + dz);
        return new ViewAnchorSource(id, portal, feet.getWorld(), shiftedArea(portal, moved.x(), moved.y(), moved.z()), moved);
    }

    /** The portal's aperture translated so its origin lands on the given point. */
    static Box shiftedArea(ILocalPortal portal, double originX, double originY, double originZ) {
        Box area = portal.getStructure().getArea();
        Vec3d origin = portal.getOrigin();
        double dx = originX - origin.x();
        double dy = originY - origin.y();
        double dz = originZ - origin.z();
        return new Box(area.getXa() + dx, area.getXb() + dx, area.getYa() + dy, area.getYb() + dy, area.getZa() + dz, area.getZb() + dz);
    }

    /** A personal view costs one stream per viewer, so it gets the aperture box instead of the mesh cube. */
    boolean personal() {
        return !id.equals(portal.getId());
    }

    boolean matches(ViewSession session) {
        return session.world.equals(world) && session.portalCenterX == origin.x()
            && session.portalCenterY == origin.y() && session.portalCenterZ == origin.z();
    }
}
