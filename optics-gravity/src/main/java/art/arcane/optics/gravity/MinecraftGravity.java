package art.arcane.optics.gravity;

import art.arcane.optics.crossing.GravityFrame;
import art.arcane.optics.crossing.GravityRotations;
import art.arcane.optics.crossing.LookTransfer;
import art.arcane.optics.crossing.Pose;
import art.arcane.optics.crossing.PoseTransform;
import art.arcane.optics.frame.AxisPermutation;
import art.arcane.optics.math.Angles;
import art.arcane.optics.math.Box;
import art.arcane.optics.math.Face;
import art.arcane.optics.math.Vec3d;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Optional;

public final class MinecraftGravity {
    private static final double[] FIT_STEPS = {0.0D, 0.25D, 0.5D, 1.0D};

    private MinecraftGravity() {
    }

    public static GravityFrame frame(Entity entity) {
        return GravityRuntime.frame(entity);
    }

    public static GravityFrame fromIndex(int permutationIndex) {
        return GravityRotations.frame(GravityRotations.index(AxisPermutation.ofIndex(permutationIndex)));
    }

    public static Vec3 local(GravityFrame frame, Vec3 vector) {
        return transform(frame.orientation().inverse().x(), frame.orientation().inverse().y(), frame.orientation().inverse().z(), vector);
    }

    public static Vec3 world(GravityFrame frame, Vec3 vector) {
        return transform(frame.orientation().x(), frame.orientation().y(), frame.orientation().z(), vector);
    }

    public static Angles.Look worldLook(Entity entity) {
        Angles.Look look = new Angles.Look(entity.getYRot(), entity.getXRot());
        GravityFrame frame = frame(entity);
        return frame.equals(GravityFrame.WORLD) ? look : LookTransfer.of(look, frame.orientation()).look();
    }

    public static Angles.Look localLook(Entity entity, Angles.Look world) {
        GravityFrame frame = frame(entity);
        return frame.equals(GravityFrame.WORLD) ? world : LookTransfer.of(world, frame.orientation().inverse()).look();
    }

    public static AABB bounds(Entity entity, Vec3 feet) {
        EntityDimensions dimensions = entity.getDimensions(entity.getPose());
        return bounds(frame(entity), dimensions, feet);
    }

    public static AABB bounds(GravityFrame frame, EntityDimensions dimensions, Vec3 feet) {
        Box box = frame.bounds(new Vec3d(feet.x, feet.y, feet.z), dimensions.width(), dimensions.height());
        return new AABB(box.getXa(), box.getYa(), box.getZa(), box.getXb(), box.getYb(), box.getZb());
    }

    public static Vec3 eye(GravityFrame frame, Vec3 feet, double height) {
        Face up = frame.up();
        return feet.add(up.x() * height, up.y() * height, up.z() * height);
    }

    public static BlockPos support(Entity entity, float offset) {
        Face down = frame(entity).down();
        return BlockPos.containing(entity.position().add(down.x() * offset, down.y() * offset, down.z() * offset));
    }

    public static AABB transformBox(GravityFrame frame, AABB box, Vec3 origin, boolean toLocal) {
        Vec3 minimum = new Vec3(box.minX, box.minY, box.minZ).subtract(origin);
        Vec3 maximum = new Vec3(box.maxX, box.maxY, box.maxZ).subtract(origin);
        minimum = toLocal ? local(frame, minimum) : world(frame, minimum);
        maximum = toLocal ? local(frame, maximum) : world(frame, maximum);
        return new AABB(Math.min(minimum.x, maximum.x), Math.min(minimum.y, maximum.y), Math.min(minimum.z, maximum.z),
            Math.max(minimum.x, maximum.x), Math.max(minimum.y, maximum.y), Math.max(minimum.z, maximum.z));
    }

    /**
     * Switches the physics frame of an entity that holds gravity. With {@link GravityRuntime#FIT} the box pivots about
     * its centre and the turn is refused when no nearby placement fits; with {@link GravityRuntime#KEEP_LOOK} yaw and
     * pitch are re-expressed so the entity keeps looking at the same world point.
     */
    static boolean apply(Entity entity, GravityFrame from, GravityFrame to, int flags) {
        GravityHolder holder = (GravityHolder) entity;
        Vec3 feet = entity.position();
        if ((flags & GravityRuntime.FIT) != 0) {
            feet = fit(entity, from, to);
            if (feet == null) {
                return false;
            }
        }
        if ((flags & GravityRuntime.KEEP_LOOK) != 0) {
            relook(entity, from, to);
        }
        holder.opticsGravity(to);
        entity.mainSupportingBlockPos = Optional.empty();
        entity.setOnGround(false);
        entity.resetFallDistance();
        if (!feet.equals(entity.position())) {
            GravityMotion.moveTo(entity, feet);
        }
        entity.setBoundingBox(bounds(to, entity.getDimensions(entity.getPose()), feet));
        return true;
    }

    static Vec3 fit(Entity entity, GravityFrame from, GravityFrame to) {
        EntityDimensions dimensions = entity.getDimensions(entity.getPose());
        Vec3 centre = bounds(from, dimensions, entity.position()).getCenter();
        Vec3 found = fit(entity, to, dimensions, centre);
        if (found == null && entity instanceof Player) {
            found = fit(entity, to, entity.getDimensions(net.minecraft.world.entity.Pose.SWIMMING), centre);
        }
        return found;
    }

    private static Vec3 fit(Entity entity, GravityFrame to, EntityDimensions dimensions, Vec3 centre) {
        Face up = to.up();
        Vec3 upVector = new Vec3(up.x(), up.y(), up.z());
        Vec3 pivot = centre.subtract(upVector.scale(dimensions.height() * 0.5D));
        for (double step : FIT_STEPS) {
            for (Vec3 offset : offsets(to, step)) {
                Vec3 feet = pivot.add(offset);
                if (entity.level().noCollision(entity, bounds(to, dimensions, feet))) {
                    return feet;
                }
            }
        }
        return null;
    }

    private static Vec3[] offsets(GravityFrame frame, double step) {
        if (step == 0.0D) {
            return new Vec3[]{Vec3.ZERO};
        }
        return new Vec3[]{world(frame, new Vec3(0.0D, step, 0.0D)), world(frame, new Vec3(step, 0.0D, 0.0D)),
            world(frame, new Vec3(-step, 0.0D, 0.0D)), world(frame, new Vec3(0.0D, 0.0D, step)), world(frame, new Vec3(0.0D, 0.0D, -step))};
    }

    static void relook(Entity entity, GravityFrame from, GravityFrame to) {
        float yaw = entity.getYRot();
        float previousYaw = entity.yRotO;
        float body = yaw;
        float previousBody = previousYaw;
        float head = yaw;
        float previousHead = previousYaw;
        if (entity instanceof LivingEntity living) {
            body = living.yBodyRot;
            previousBody = living.yBodyRotO;
            head = living.yHeadRot;
            previousHead = living.yHeadRotO;
        }
        Pose pose = new Pose(Vec3d.ZERO, Vec3d.ZERO, Vec3d.ZERO, Vec3d.ZERO, yaw, entity.getXRot(), previousYaw, entity.xRotO,
            body, previousBody, head, previousHead);
        Pose world = from.equals(GravityFrame.WORLD) ? pose : PoseTransform.orient(pose, from.orientation());
        Pose local = to.equals(GravityFrame.WORLD) ? world : PoseTransform.orient(world, to.orientation().inverse());
        entity.setYRot(local.yaw());
        entity.setXRot(local.pitch());
        entity.yRotO = local.previousYaw();
        entity.xRotO = local.previousPitch();
        if (entity instanceof LivingEntity living) {
            living.yBodyRot = local.bodyYaw();
            living.yBodyRotO = local.previousBodyYaw();
            living.setYHeadRot(local.headYaw());
            living.yHeadRotO = local.previousHeadYaw();
        }
    }

    private static Vec3 transform(Face x, Face y, Face z, Vec3 vector) {
        return new Vec3(component(x, y, z, vector, 0), component(x, y, z, vector, 1), component(x, y, z, vector, 2));
    }

    private static double component(Face x, Face y, Face z, Vec3 vector, int axis) {
        if (x.axisIndex() == axis) {
            return x.sign() * vector.x;
        }
        if (y.axisIndex() == axis) {
            return y.sign() * vector.y;
        }
        return z.sign() * vector.z;
    }
}
