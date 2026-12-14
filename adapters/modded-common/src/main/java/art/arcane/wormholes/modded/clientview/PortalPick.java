package art.arcane.wormholes.modded.clientview;

import art.arcane.optics.transform.Affine;
import art.arcane.optics.stream.ViewStreamMessage.PortalAffine;
import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.optics.interaction.ViewPick.Opening;
import art.arcane.optics.interaction.ViewPick.Segment;
import art.arcane.optics.interaction.ViewPick;
import art.arcane.optics.math.Vec3d;
import art.arcane.wormholes.modded.seamless.RemoteRoute;
import art.arcane.wormholes.network.client.TravelMessage;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySelector;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

public record PortalPick(TravelMessage.TravelBegin portal, Vec3d entry, HitResult hit, Affine transform) {
    public PortalPick(TravelMessage.TravelBegin portal, Vec3d entry, HitResult hit) {
        this(portal, entry, hit, Affine.of(portal.sourceToDestination()));
    }

    public record Target(RemoteRoute route, PortalPick pick) {
        ServerLevel level() {
            return route.level();
        }

        void run(ServerPlayer player, Runnable action) {
            PortalInteractionContext.run(player, level(), pick, action);
        }

        // Echo the server result on the route that was picked, even while a full column refresh is pending.
        void update(ServerPlayer player, BlockPos pos) {
            if (route.closed() || !level().isInWorldBounds(pos) || !level().hasChunkAt(pos)
                || !MinecraftSeamlessTravel.visibleColumn(route, player, pos)) {
                return;
            }
            var packet = new ClientboundBlockUpdatePacket(pos, level().getBlockState(pos));
            if (route.resident()) {
                if (route.opened()) {
                    route.viewer().send(packet);
                }
            } else if (player.level() == level()) {
                player.connection.send(packet);
            }
        }
    }

    public static boolean usesItemRay(ItemStack stack) {
        return stack.getItem() instanceof BucketItem || stack.is(Items.GLASS_BOTTLE);
    }

    public static ClipContext.Fluid useFluid(Player player) {
        for (var hand : InteractionHand.values()) {
            var item = player.getItemInHand(hand);
            if (item.is(Items.BUCKET) || item.is(Items.GLASS_BOTTLE)) {
                return ClipContext.Fluid.SOURCE_ONLY;
            }
            if (item.getItem() instanceof BucketItem) {
                break;
            }
        }
        return ClipContext.Fluid.NONE;
    }

    public boolean crosses(ApertureDescriptor surface) {
        return crosses(surface, null);
    }

    public boolean crosses(ApertureDescriptor surface, PortalAffine sample) {
        return Opening.readOnly(portal.sourcePortal(), portal.generation(), surface).withAffine(sample)
            .crossingFraction(transform.point(entry), vector(hit.getLocation())) < 1;
    }

    public TravelMessage.PortalUse request() {
        return hit instanceof EntityHitResult entity
            ? new TravelMessage.PortalUse(portal.token(), portal.generation(), true, entity.getEntity().getId())
            : new TravelMessage.PortalUse(portal.token(), portal.generation(), false, ((BlockHitResult) hit).getBlockPos().asLong());
    }

    public static PortalPick trace(Player player, Iterable<TravelMessage.TravelBegin> portals,
                                   Function<TravelMessage.TravelBegin, Level> destination) {
        return aim(player, portals, destination, List.of(), ClipContext.Fluid.NONE).target();
    }

    public record Aim(ViewPick.Outcome outcome, PortalPick target) {
        public static final Aim LOCAL = new Aim(ViewPick.Outcome.LOCAL, null);

        public boolean captured() {
            return outcome != ViewPick.Outcome.LOCAL;
        }
    }

    public static Aim aim(Player player, Iterable<TravelMessage.TravelBegin> portals,
                          Function<TravelMessage.TravelBegin, Level> destination,
                          List<Opening<TravelMessage.TravelBegin>> barriers, ClipContext.Fluid fluid) {
        return aim(player, portals, destination, barriers, fluid, ignored -> null);
    }

    public static Aim aim(Player player, Iterable<TravelMessage.TravelBegin> portals,
                          Function<TravelMessage.TravelBegin, Level> destination,
                          List<Opening<TravelMessage.TravelBegin>> barriers, ClipContext.Fluid fluid,
                          Function<TravelMessage.TravelBegin, PortalAffine> samples) {
        List<Opening<TravelMessage.TravelBegin>> openings = new ArrayList<>(barriers);
        String dimension = player.level().dimension().identifier().toString();
        for (var portal : portals) {
            if (portal.sourceWorld().equals(dimension)) {
                openings.add(new Opening<>(portal.sourcePortal(), portal.generation(), portal.sourceGeometry(),
                    portal.sourceToDestination(), portal).withAffine(samples.apply(portal)));
            }
        }
        if (openings.isEmpty()) {
            return Aim.LOCAL;
        }
        var reach = new ViewPick.Reach(player.blockInteractionRange(), player.entityInteractionRange());
        ViewPick<TravelMessage.TravelBegin, HitResult> result = ViewPick.trace(vector(player.getEyePosition()),
            vector(player.getLookAngle()), reach, openings, (route, start, end, limits) -> {
                Level world = route == null ? player.level() : destination.apply(route);
                if (world == null || route != null && !route.world().dimension().equals(world.dimension().identifier().toString())
                    || !world.hasChunksAt(BlockPos.containing(point(start)), BlockPos.containing(point(end)))) {
                    return Segment.unavailable();
                }
                HitResult hit = pick(world, player, point(start), point(end), limits.entity(), fluid);
                if (route != null && hit instanceof BlockHitResult && point(start).distanceTo(hit.getLocation()) > limits.block()) {
                    hit = null;
                }
                return new Segment<>(true, hit);
            });
        if (result.outcome() != ViewPick.Outcome.HIT) {
            return new Aim(result.outcome(), null);
        }
        var opening = result.opening();
        Affine transform = opening.sourceToDestination() == null ? Affine.of(opening.transform()) : opening.sourceToDestination();
        return new Aim(result.outcome(), new PortalPick(opening.route(), result.entry(), result.hit(), transform));
    }

    private static HitResult pick(Level level, Player player, Vec3 from, Vec3 to, double entityReach, ClipContext.Fluid fluid) {
        BlockHitResult block = level.clip(new ClipContext(from, to, ClipContext.Block.OUTLINE, fluid, player));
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

    static Vec3d vector(Vec3 point) {
        return new Vec3d(point.x, point.y, point.z);
    }

    static Vec3 point(Vec3d point) {
        return new Vec3(point.x(), point.y(), point.z());
    }
}
