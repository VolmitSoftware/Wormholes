package art.arcane.wormholes.modded.seamless;

import art.arcane.optics.crossing.StraddleGeometry;
import art.arcane.optics.frame.Similarity;
import art.arcane.optics.math.Box;
import art.arcane.optics.math.Face;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayList;
import java.util.List;

/** The destination level's part in the movement of an entity that is partly through an opening, all in source coordinates. */
public final class StraddleDestination {
    private static final double MAX_RETREAT = 0.2D;

    private StraddleDestination() {
    }

    /** The movement to solve: while destination chunks in reach are missing, its part along the portal normal backs out of the opening. */
    public static Vec3 approach(Entity entity, StraddleTracker.Straddle straddle, Vec3 movement) {
        AABB body = entity.getBoundingBox();
        if (movement.lengthSqr() == 0.0D || pastPlane(body.expandTowards(movement), straddle) == null
            || loaded(straddle.destination(), StraddleGeometry.mappedBox(pastPlane(reach(entity, movement), straddle), straddle.toward()))) {
            return movement;
        }
        Face entered = straddle.frame().view(straddle.frontSide()).getNormal();
        int axis = entered.axisIndex();
        Box through = pastPlane(body, straddle);
        double retreat = through == null ? 0.0D : Math.min(MAX_RETREAT, through.max(axis) - through.min(axis));
        return movement.with(Direction.Axis.VALUES[axis], retreat * entered.sign());
    }

    /** The given shapes with the destination's blocks behind the opening, as far as this movement and its step can reach them. */
    public static List<VoxelShape> colliders(List<VoxelShape> shapes, Entity entity, StraddleTracker.Straddle straddle, Vec3 movement) {
        Box past = movement.lengthSqr() == 0.0D ? null : pastPlane(reach(entity, movement), straddle);
        if (past == null) {
            return shapes;
        }
        Box mapped = StraddleGeometry.mappedBox(past, straddle.toward());
        if (!loaded(straddle.destination(), mapped)) {
            return shapes;
        }
        List<VoxelShape> colliders = new ArrayList<>();
        Similarity back = straddle.toward().inverse();
        for (VoxelShape shape : StraddleCollision.blockCollisions(straddle.destination(), StraddleCollision.aabb(mapped), straddle.doorCollision())) {
            if (!shape.isEmpty()) {
                exitSide(shape, straddle).forAllBoxes((minX, minY, minZ, maxX, maxY, maxZ) -> colliders.add(Shapes.create(
                    StraddleCollision.aabb(StraddleGeometry.mappedBox(new Box(minX, maxX, minY, maxY, minZ, maxZ), back)))));
            }
        }
        if (colliders.isEmpty()) {
            return shapes;
        }
        colliders.addAll(shapes);
        return colliders;
    }

    private static AABB reach(Entity entity, Vec3 movement) {
        return entity.getBoundingBox().expandTowards(movement).expandTowards(0.0D, entity.maxUpStep(), 0.0D);
    }

    /** The part of a source box beyond the portal plane, or null when it does not reach through the opening. */
    private static Box pastPlane(AABB box, StraddleTracker.Straddle straddle) {
        if (straddle.destination() == null || !StraddleCollision.aabb(straddle.slab()).intersects(box)) {
            return null;
        }
        Box past = StraddleGeometry.clipToFront(StraddleCollision.box(box), straddle.frame(), straddle.origin(), !straddle.frontSide());
        int axis = straddle.frame().getNormal().axisIndex();
        return past.max(axis) > past.min(axis) ? past : null;
    }

    // The client is never held: the server starts the crossing when terrain is missing there, and a fall stopped at the plane would hurt.
    // On the server getChunkNow, unlike a block read, does not wait for a chunk that is still generating.
    private static boolean loaded(Level level, Box box) {
        if (level.isClientSide()) {
            return true;
        }
        int lastX = Mth.floor(box.getXb()) >> 4;
        int lastZ = Mth.floor(box.getZb()) >> 4;
        for (int x = Mth.floor(box.getXa()) >> 4; x <= lastX; x++) {
            for (int z = Mth.floor(box.getZa()) >> 4; z <= lastZ; z++) {
                if (level.getChunkSource().getChunkNow(x, z) == null) {
                    return false;
                }
            }
        }
        return true;
    }

    private static VoxelShape exitSide(VoxelShape shape, StraddleTracker.Straddle straddle) {
        AABB bounds = shape.bounds();
        Box clipped = StraddleGeometry.clipToFront(StraddleCollision.box(bounds), straddle.destinationFrame(), straddle.destinationOrigin(), straddle.exitFront());
        if (clipped.sizeX() <= 0.0D || clipped.sizeY() <= 0.0D || clipped.sizeZ() <= 0.0D) {
            return Shapes.empty();
        }
        AABB kept = StraddleCollision.aabb(clipped);
        return kept.equals(bounds) ? shape : Shapes.join(shape, Shapes.create(kept), BooleanOp.AND);
    }
}
