package art.arcane.wormholes.modded.clientview;

import art.arcane.optics.frame.Similarity;
import art.arcane.optics.math.Vec3d;
import art.arcane.wormholes.network.client.TravelMessage;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySelector;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.function.Function;

public record PortalPick(TravelMessage.TravelBegin portal, HitResult hit) {
    public TravelMessage.PortalUse request() {
        return hit instanceof EntityHitResult entity
            ? new TravelMessage.PortalUse(portal.token(), portal.generation(), true, entity.getEntity().getId())
            : new TravelMessage.PortalUse(portal.token(), portal.generation(), false, ((BlockHitResult) hit).getBlockPos().asLong());
    }

    public static PortalPick trace(Player player, Iterable<TravelMessage.TravelBegin> portals,
                                   Function<TravelMessage.TravelBegin, Level> destination) {
        Vec3 eye = player.getEyePosition();
        double reach = Math.max(player.blockInteractionRange(), player.entityInteractionRange());
        Vec3 end = eye.add(player.getLookAngle().normalize().scale(reach));
        Vec3d from = vector(eye);
        Vec3d to = vector(end);
        String dimension = player.level().dimension().identifier().toString();
        double first = Double.POSITIVE_INFINITY;
        TravelMessage.TravelBegin selected = null;
        for (TravelMessage.TravelBegin portal : portals) {
            if (!portal.sourceWorld().equals(dimension)) {
                continue;
            }
            double fraction = portal.sourceGeometry().crossingFraction(from, to);
            if (fraction < first) {
                first = fraction;
                selected = portal;
            }
        }
        if (selected == null || first >= 1.0D) {
            return null;
        }
        Vec3 entry = eye.lerp(end, first);
        if (!player.level().hasChunksAt(BlockPos.containing(eye), BlockPos.containing(entry))
            || pick(player.level(), player, eye, entry, player.entityInteractionRange()) != null) {
            return null;
        }
        Level level = destination.apply(selected);
        if (level == null || !level.dimension().identifier().toString().equals(selected.world().dimension())) {
            return null;
        }
        Similarity transform = selected.sourceToDestination();
        Vec3 start = point(transform, vector(entry));
        Vec3 finish = point(transform, to);
        if (!level.hasChunksAt(BlockPos.containing(start), BlockPos.containing(finish))) {
            return null;
        }
        double spent = eye.distanceTo(entry);
        HitResult target = pick(level, player, start, finish, (player.entityInteractionRange() - spent) * transform.scale());
        if (target == null || target instanceof BlockHitResult
            && start.distanceTo(target.getLocation()) > (player.blockInteractionRange() - spent) * transform.scale()) {
            return null;
        }
        return new PortalPick(selected, target);
    }

    private static HitResult pick(Level level, Player player, Vec3 from, Vec3 to, double entityReach) {
        BlockHitResult block = level.clip(new ClipContext(from, to, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
        HitResult nearest = block.getType() == HitResult.Type.MISS ? null : block;
        if (entityReach <= 0.0D) {
            return nearest;
        }
        double distance = Math.min(entityReach, from.distanceTo(nearest == null ? to : block.getLocation()));
        for (Entity entity : level.getEntities(player, new AABB(from, to).inflate(1.0D), EntitySelector.CAN_BE_PICKED)) {
            AABB bounds = entity.getBoundingBox().inflate(entity.getPickRadius());
            Vec3 location = bounds.contains(from) ? from : bounds.clip(from, to).orElse(null);
            if (location != null && from.distanceTo(location) < distance) {
                nearest = new EntityHitResult(entity, location);
                distance = from.distanceTo(location);
            }
        }
        return nearest;
    }

    private static Vec3d vector(Vec3 point) {
        return new Vec3d(point.x, point.y, point.z);
    }

    private static Vec3 point(Similarity transform, Vec3d point) {
        Vec3d mapped = transform.point(point);
        return new Vec3(mapped.x(), mapped.y(), mapped.z());
    }
}
