package art.arcane.wormholes.modded;

import art.arcane.optics.math.Vec3d;
import art.arcane.optics.math.Box;
import art.arcane.optics.portal.PortalPose;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

final class PortalFootprint {
    private PortalFootprint() {}

    static Box area(PortalPose pose, double padding) {
        AABB bounds = bounds(pose).inflate(padding);
        return new Box(bounds.minX, bounds.maxX, bounds.minY, bounds.maxY, bounds.minZ, bounds.maxZ);
    }

    static AABB bounds(PortalPose pose) {
        Vec3d center = pose.center();
        Vec3d extent = extent(pose.right().multiply(pose.width()), pose.up().multiply(pose.height()));
        return new AABB(center.x() - extent.x(), center.y() - extent.y(), center.z() - extent.z(),
            center.x() + extent.x(), center.y() + extent.y(), center.z() + extent.z());
    }

    static boolean contains(PortalPose pose, BlockPos position) {
        Vec3d offset = new Vec3d(position.getX() + 0.5, position.getY() + 0.5, position.getZ() + 0.5).subtract(pose.center());
        return within(offset, pose.normal(), 0) && within(offset, pose.right(), pose.width()) && within(offset, pose.up(), pose.height());
    }

    private static boolean within(Vec3d offset, Vec3d axis, double span) {
        double projected = Math.abs(axis.x()) + Math.abs(axis.y()) + Math.abs(axis.z());
        if (span == 0 && projected <= 1 + 1.0E-12D) {
            // A cardinal plane exactly between blocks belongs to the floor(center) block, as in cells().
            double distance = offset.dot(axis) * Math.signum(axis.x() + axis.y() + axis.z());
            return distance > -0.5 + 1.0E-9D && distance <= 0.5 + 1.0E-9D;
        }
        return 2 * Math.abs(offset.dot(axis)) < span + projected - 1.0E-9D;
    }

    private static Vec3d extent(Vec3d right, Vec3d up) {
        return new Vec3d((Math.abs(right.x()) + Math.abs(up.x())) * 0.5,
            (Math.abs(right.y()) + Math.abs(up.y())) * 0.5, (Math.abs(right.z()) + Math.abs(up.z())) * 0.5);
    }

    /** Conservative coverage for claim checks. Splitting into unit tiles avoids scanning a tilted opening's entire enclosing volume. */
    static List<BlockPos> cells(PortalPose pose) {
        int columns = (int) Math.ceil(pose.width());
        int rows = (int) Math.ceil(pose.height());
        Vec3d extent = extent(pose.right().multiply(pose.width() / columns), pose.up().multiply(pose.height() / rows));
        Set<BlockPos> cells = new LinkedHashSet<>();
        for (int column = 0; column < columns; column++) {
            for (int row = 0; row < rows; row++) {
                Vec3d middle = pose.point((column + 0.5) / columns, (row + 0.5) / rows);
                int minX = floor(middle.x() - extent.x());
                int minY = floor(middle.y() - extent.y());
                int minZ = floor(middle.z() - extent.z());
                for (int x = minX; x <= last(middle.x() + extent.x(), minX); x++) {
                    for (int y = minY; y <= last(middle.y() + extent.y(), minY); y++) {
                        for (int z = minZ; z <= last(middle.z() + extent.z(), minZ); z++) {
                            cells.add(new BlockPos(x, y, z));
                        }
                    }
                }
            }
        }
        return List.copyOf(cells);
    }

    private static int floor(double min) {
        return (int) Math.floor(min + 1.0E-9D);
    }

    private static int last(double max, int min) {
        return Math.max(min, (int) Math.floor(max - 1.0E-9D));
    }
}
