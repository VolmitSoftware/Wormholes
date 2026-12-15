package art.arcane.wormholes.modded;

import art.arcane.optics.frame.Frame;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.portal.PortalPose;
import art.arcane.optics.transform.Quaternion;
import art.arcane.wormholes.WandSelectionGeometry;
import art.arcane.wormholes.network.client.PortalGrabExtension.Action;
import art.arcane.wormholes.network.client.PortalGrabExtension.Gesture;
import art.arcane.wormholes.modded.clientview.PortalGrabChannel;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Server-thread wand grabs. Clients request adjustments, never a portal ID or a world position. */
final class PortalGrab {
    private static final double REACH = 16;
    private final WormholesModRuntime runtime;
    private final Map<UUID, Held> held = new HashMap<>();

    PortalGrab(WormholesModRuntime runtime) {
        this.runtime = runtime;
    }

    boolean holding(ServerPlayer player) {
        Held active = held.get(player.getUUID());
        return active != null && active.owner == player;
    }

    void input(ServerPlayer player, Gesture gesture) {
        Action action = gesture.action();
        Held active = held.get(player.getUUID());
        if (active != null && active.owner != player) {
            return;
        }
        if (active == null) {
            if (action.grab() && player.isShiftKeyDown() && usable(player)) {
                Target target = pick(runtime, player);
                if (target != null && editable(player, target.portal())
                    && held.values().stream().noneMatch(other -> other.portal == target.portal())) {
                    Grip grip = new Grip(target.portal().pose(), target.hit());
                    held.put(player.getUUID(), new Held(player, target.portal(), grip, action == Action.GRAB_FREE));
                }
            }
            PortalGrabChannel.held(player, holding(player));
            return;
        }
        if (action.release() || action == Action.CANCEL) {
            // Movement packets can update sneak before the server drains the gesture queue.
            boolean snap = !active.controls && (action == Action.RELEASE_SNAPPED || action == Action.RELEASE && player.isShiftKeyDown());
            boolean commit = action.release() && follow(player, active, true, snap);
            finish(player, commit);
        } else if (action.grab()) {
            PortalGrabChannel.held(player, true);
        } else if (active.controls || !action.explicitControls()) {
            active.grip.adjust(player, gesture);
        }
    }

    void tick() {
        if (held.isEmpty()) {
            return;
        }
        for (UUID id : List.copyOf(held.keySet())) {
            Held active = held.get(id);
            ServerPlayer player = runtime.server().getPlayerList().getPlayer(id);
            if (player != active.owner) {
                held.remove(id).portal.placement().cancel();
                runtime.portals().placementChanged();
            } else if (!follow(player, active, false, !active.controls && player.isShiftKeyDown())) {
                finish(player, false);
            }
        }
    }

    private boolean follow(ServerPlayer player, Held active, boolean releasing, boolean snap) {
        MinecraftPortal portal = active.portal;
        if (!usable(player) || runtime.portals().get(portal.getId()) != portal || !editable(player, portal)) {
            return false;
        }
        PortalPose next = active.grip.follow(player, snap);
        boolean changed = !next.equals(portal.pose());
        boolean outline = active.controls && !releasing && !next.equals(active.grip.sent);
        if (!changed && !releasing && !outline) {
            return true;
        }
        ServerLevel level = runtime.portals().resolveLevel(portal);
        List<BlockPos> cells = PortalFootprint.cells(next);
        for (BlockPos cell : cells) {
            if (level.isOutsideBuildHeight(cell.getY()) || !level.getWorldBorder().isWithinBounds(cell)) {
                return false;
            }
        }
        if (!runtime.access().canPlace(new MinecraftAccessService.Placement(player, level, cells, MinecraftAccessService.PlacementKind.WAND))) {
            return false;
        }
        if (changed) {
            portal.placement().preview(next, level.getGameTime());
            runtime.portals().placementChanged();
        }
        if (outline) {
            // Also works edge-on and on an unlinked portal with no destination stream.
            PortalGrabChannel.outline(player, next);
            active.grip.sent = next;
        }
        return true;
    }

    private static boolean usable(ServerPlayer player) {
        return player.isAlive() && !player.hasDisconnected() && !player.isSpectator()
            && MinecraftPortalTools.isWand(player.getMainHandItem());
    }

    private boolean editable(ServerPlayer player, MinecraftPortal portal) {
        return portal.isOpen() && !portal.isManaged()
            && Math.ceil(portal.pose().width()) * Math.ceil(portal.pose().height()) <= WandSelectionGeometry.MAX_DRAWN_CELLS
            && runtime.portals().resolveLevel(portal) == player.level()
            && runtime.portals().canManage(player, portal) && runtime.access().permission(player, portal.getType().permission());
    }

    void finish(ServerPlayer player, boolean commit) {
        if (!holding(player)) {
            return;
        }
        Held active = held.remove(player.getUUID());
        try {
            if (!commit) {
                active.portal.placement().cancel();
                runtime.portals().placementChanged();
            } else if (active.portal.placement().commit()) {
                runtime.portals().save(active.portal);
            }
        } finally {
            PortalGrabChannel.held(player, false);
        }
    }

    void close() {
        for (var entry : held.entrySet()) {
            entry.getValue().portal.placement().cancel();
            ServerPlayer player = runtime.server().getPlayerList().getPlayer(entry.getKey());
            if (player == entry.getValue().owner) {
                PortalGrabChannel.held(player, false);
            }
        }
        held.clear();
    }

    static Target pick(WormholesModRuntime runtime, ServerPlayer player) {
        Vec3 eye = player.getEyePosition();
        Vec3 look = player.getLookAngle();
        BlockHitResult obstacle = player.level().clip(new ClipContext(eye, eye.add(look.scale(REACH)),
            ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
        double limit = obstacle.getType() == HitResult.Type.MISS ? REACH : eye.distanceTo(obstacle.getLocation()) + 1.0E-5D;
        Target nearest = null;
        Vec3d origin = vector(eye);
        Vec3d direction = vector(look);
        for (MinecraftPortal portal : runtime.portals().nearby(player.level(), eye.x, eye.z)) {
            var hit = portal.pose().pick(origin, direction, limit, portal::containsPose);
            if (hit != null) {
                nearest = new Target(portal, hit);
                limit = hit.distance();
            }
        }
        return nearest;
    }

    private static Vec3d vector(Vec3 value) {
        return new Vec3d(value.x, value.y, value.z);
    }

    record Target(MinecraftPortal portal, PortalPose.Hit hit) {}
    private record Held(ServerPlayer owner, MinecraftPortal portal, Grip grip, boolean controls) {}

    /** Free adjustments follow the player. A tap rebases the adjustment onto the selected face. */
    static final class Grip {
        private final double u;
        private final double v;
        private double distance;
        private double width;
        private double height;
        private Quaternion offset = Quaternion.IDENTITY;
        private PortalPose last;
        private PortalPose sent;
        private boolean locked;
        private boolean snapNext;
        private Vec3d alignedFeet;
        private Quaternion lastBasis;

        Grip(PortalPose pose, PortalPose.Hit hit) {
            last = pose;
            u = hit.u();
            v = hit.v();
            distance = hit.distance();
            width = pose.width();
            height = pose.height();
        }

        private void adjust(ServerPlayer player, Gesture gesture) {
            // Several gestures may arrive before the next tick. Resolve a tap before a fine
            // adjustment, or a locked turn before unlocking. Only publish the final pose.
            if (snapNext || locked && gesture.action() == Action.UNLOCK_SNAP) {
                follow(player, false);
            }
            adjust(gesture.action(), gesture.steps());
        }

        void adjust(Action action, int amount) {
            switch (action) {
                case SNAP -> snapNext = true;
                case LOCK_SNAP -> {
                    locked = true;
                    snapNext = true;
                }
                case UNLOCK_SNAP -> {
                    if (locked && lastBasis != null) {
                        offset = lastBasis.conjugate().multiply(last.rotation()).normalize();
                    }
                    locked = false;
                }
                case DISTANCE -> {
                    alignedFeet = null;
                    distance = Math.clamp(distance + amount * 0.5D, 0.5D, REACH);
                }
                case YAW -> rotate(Vec3d.UNIT_Y, amount);
                case PITCH -> rotate(Vec3d.UNIT_X.negate(), amount);
                case ROLL -> rotate(Vec3d.UNIT_Z, amount);
                case SIZE -> {
                    double factor = Math.pow(2.0D, amount / 8.0D);
                    double w = width * factor;
                    double h = height * factor;
                    if (w >= 0.25D && h >= 0.25D && Math.ceil(w) * Math.ceil(h) <= WandSelectionGeometry.MAX_DRAWN_CELLS) {
                        alignedFeet = null;
                        width = w;
                        height = h;
                    }
                }
            }
        }

        private void rotate(Vec3d axis, int steps) {
            alignedFeet = null;
            offset = offset.multiply(Quaternion.axisAngleDegrees(axis, (locked ? 90.0D : 5.0D) * steps)).normalize();
        }

        private PortalPose follow(ServerPlayer player, boolean snap) {
            return follow(vector(player.getEyePosition()), vector(player.getLookAngle()), player.getYRot(), snap, player.getY());
        }

        PortalPose follow(Vec3d eye, Vec3d direction, float yaw, boolean snap) {
            return follow(eye, direction, yaw, snap, eye.y());
        }

        PortalPose follow(Vec3d eye, Vec3d direction, float yaw, boolean snap, double feetY) {
            Vec3d ray = direction.normalize();
            Vec3d normal = ray.negate();
            Vec3d up = Vec3d.UNIT_Y;
            // At straight up/down world up is parallel to the ray. Use the player's yaw
            // so the opening doesn't flip as the look vector rounds through vertical.
            if (Math.abs(ray.y()) > 0.999999) {
                double angle = Math.toRadians(yaw);
                up = new Vec3d(Math.sin(angle) * ray.y(), 0, -Math.cos(angle) * ray.y());
            }
            Quaternion basis = Quaternion.lookAlong(normal, up);
            Vec3d anchor = eye.add(ray.multiply(distance));
            // Releasing Shift can change eye height a tick after SNAP. It isn't a step away from the grid.
            if (alignedFeet != null && (alignedFeet.x() != eye.x() || alignedFeet.y() != feetY
                || alignedFeet.z() != eye.z() || !basis.equals(lastBasis))) {
                alignedFeet = null;
            }
            lastBasis = basis;
            Quaternion rotation = basis.multiply(offset);
            Frame frame = null;
            if (snap || snapNext || locked || alignedFeet != null) {
                frame = PortalPlacement.nearestFrame(rotation.rotate(Vec3d.UNIT_Z), rotation);
                rotation = Quaternion.lookAlong(frame.getNormal().toVector(), frame.getUp().toVector());
                if (snapNext) {
                    offset = basis.conjugate().multiply(rotation).normalize();
                    snapNext = false;
                }
                if (!snap && alignedFeet == null) {
                    alignedFeet = new Vec3d(eye.x(), feetY, eye.z());
                }
            }
            Vec3d pivot = rotation.rotate(new Vec3d((0.5 - u) * width, (v - 0.5) * height, 0));
            Vec3d center = anchor.subtract(pivot);
            if (frame != null) {
                center = new Vec3d(align(center.x(), frame, 0), align(center.y(), frame, 1), align(center.z(), frame, 2));
            }
            if (last.width() == width && last.height() == height && last.center().distance(center) < 1e-9
                && last.normal().distance(rotation.rotate(Vec3d.UNIT_Z)) < 1e-12
                && last.up().distance(rotation.rotate(Vec3d.UNIT_Y)) < 1e-12) {
                return last;
            }
            return last = new PortalPose(center, rotation, width, height);
        }

        private double align(double value, Frame frame, int axis) {
            // Odd spans straddle a block centre, even spans a seam. Depth and fractional
            // spans can sit on either a face or a centre without changing the size.
            double span = frame.getRight().axisIndex() == axis ? width : frame.getUp().axisIndex() == axis ? height : 0;
            if (span == 0 || Math.abs(span - Math.rint(span)) > 1e-9) {
                return Math.round(value * 2) * 0.5;
            }
            return Math.round(span) % 2 == 0 ? Math.round(value) : Math.floor(value) + 0.5;
        }
    }
}
