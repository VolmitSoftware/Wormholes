package art.arcane.wormholes.modded.seamless;

import art.arcane.optics.crossing.StraddleGeometry;
import art.arcane.optics.math.Box;
import art.arcane.wormholes.network.client.TravelMessage;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.BlockCollisions;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayList;
import java.util.List;

public final class StraddleCollision {

    private StraddleCollision() {
    }

    public static Iterable<VoxelShape> thisSide(Iterable<VoxelShape> shapes, StraddleTracker.Straddle straddle) {
        List<VoxelShape> kept = new ArrayList<>();
        for (VoxelShape shape : shapes) {
            if (shape.isEmpty()) {
                continue;
            }
            VoxelShape clipped = sourceShape(shape, straddle);
            if (!clipped.isEmpty()) {
                kept.add(clipped);
            }
        }
        return kept;
    }

    public static boolean inWall(Entity entity, StraddleTracker.Straddle straddle) {
        float width = entity.getBbWidth() * 0.8F;
        AABB eye = AABB.ofSize(entity.getEyePosition(), width, 1.0E-6D, width);
        Box clipped = StraddleGeometry.clipToFront(box(eye), straddle.frame(), straddle.origin(), straddle.frontSide());
        double depth = switch (straddle.frame().getNormal().getAxis()) {
            case X -> clipped.sizeX();
            case Y -> clipped.sizeY();
            case Z -> clipped.sizeZ();
        };
        if (depth <= 0.0D) {
            return false;
        }
        AABB front = aabb(clipped);
        Level level = entity.level();
        for (BlockPos position : BlockPos.betweenClosed(Mth.floor(front.minX), Mth.floor(front.minY), Mth.floor(front.minZ),
            Mth.floor(front.maxX), Mth.floor(front.maxY), Mth.floor(front.maxZ))) {
            BlockState state = level.getBlockState(position);
            if (!state.isAir() && state.isSuffocating(level, position)
                && Shapes.joinIsNotEmpty(sourceShape(state.getCollisionShape(level, position).move(position), straddle), Shapes.create(front), BooleanOp.AND)) {
                return true;
            }
        }
        return false;
    }

    public static boolean fits(Entity entity, AABB bounds, StraddleTracker.Straddle straddle) {
        AABB front = aabb(StraddleGeometry.clipToFront(box(bounds), straddle.frame(), straddle.origin(), straddle.frontSide()));
        Level level = entity.level();
        VoxelShape body = Shapes.create(front);
        for (VoxelShape shape : level.getBlockCollisions(entity, front)) {
            if (Shapes.joinIsNotEmpty(sourceShape(shape, straddle), body, BooleanOp.AND)) {
                return false;
            }
        }
        return level.noEntityCollision(entity, front) && level.noBorderCollision(entity, front);
    }

    public static boolean obstructed(Level level, Entity entity, Box box) {
        for (VoxelShape shape : level.getBlockCollisions(entity, aabb(box))) {
            if (!shape.isEmpty()) {
                return true;
            }
        }
        return false;
    }

    public static boolean arrivalClear(Level level, Entity entity, AABB bounds, TravelMessage.DoorCollisionTarget door) {
        if (door == null) {
            return level.noCollision(entity, bounds);
        }
        for (VoxelShape shape : blockCollisions(level, bounds, door)) {
            if (!shape.isEmpty()) {
                return false;
            }
        }
        return level.noEntityCollision(entity, bounds) && level.noBorderCollision(entity, bounds);
    }

    static Iterable<VoxelShape> blockCollisions(Level level, AABB bounds, TravelMessage.DoorCollisionTarget door) {
        return door == null ? level.getBlockCollisions(null, bounds)
            : () -> new BlockCollisions<>(level, new DoorCollisionContext(door), bounds, false, (position, shape) -> shape);
    }

    private static VoxelShape sourceShape(VoxelShape shape, StraddleTracker.Straddle straddle) {
        if (shape.isEmpty()) {
            return shape;
        }
        AABB bounds = shape.bounds();
        Box slab = straddle.slab();
        if (bounds.maxX <= slab.getXa() || bounds.minX >= slab.getXb() || bounds.maxY <= slab.getYa() || bounds.minY >= slab.getYb()
            || bounds.maxZ <= slab.getZa() || bounds.minZ >= slab.getZb()) {
            return shape;
        }
        return Shapes.join(shape, straddle.sourceOpening(), BooleanOp.ONLY_FIRST);
    }

    static Box box(AABB box) {
        return new Box(box.minX, box.maxX, box.minY, box.maxY, box.minZ, box.maxZ);
    }

    static AABB aabb(Box box) {
        return new AABB(box.getXa(), box.getYa(), box.getZa(), box.getXb(), box.getYb(), box.getZb());
    }
}
