package art.arcane.wormholes.modded;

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
            if (action == Action.GRAB && player.isShiftKeyDown() && usable(player)) {
                Target target = pick(runtime, player);
                if (target != null && editable(player, target.portal())
                    && held.values().stream().noneMatch(other -> other.portal == target.portal())) {
                    held.put(player.getUUID(), new Held(player, target.portal(), new Grip(target.portal().pose(), target.hit())));
                }
            }
            PortalGrabChannel.held(player, holding(player));
            return;
        }
        if (action == Action.RELEASE || action == Action.CANCEL) {
            boolean commit = action == Action.RELEASE && follow(player, active, true);
            finish(player, commit);
        } else if (action == Action.GRAB) {
            PortalGrabChannel.held(player, true);
        } else {
            active.grip.adjust(action, gesture.steps());
        }
    }

    void tick() {
        if (held.isEmpty()) {
            return;
        }
        for (UUID id : List.copyOf(held.keySet())) {
            ServerPlayer player = runtime.server().getPlayerList().getPlayer(id);
            if (player != held.get(id).owner) {
                held.remove(id).portal.placement().cancel();
                runtime.portals().placementChanged();
            } else if (!follow(player, held.get(id), false)) {
                finish(player, false);
            }
        }
    }

    private boolean follow(ServerPlayer player, Held active, boolean releasing) {
        MinecraftPortal portal = active.portal;
        if (!usable(player) || runtime.portals().get(portal.getId()) != portal || !editable(player, portal)) {
            return false;
        }
        PortalPose next = active.grip.follow(vector(player.getEyePosition()), vector(player.getLookAngle()));
        boolean changed = !next.equals(portal.pose());
        if (!changed && !releasing) {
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
        for (MinecraftPortal portal : runtime.portals().snapshot()) {
            if (runtime.portals().resolveLevel(portal) == player.level()) {
                var hit = portal.pose().pick(vector(eye), vector(look), limit, portal::containsPose);
                if (hit != null) {
                    nearest = new Target(portal, hit);
                    limit = hit.distance();
                }
            }
        }
        return nearest;
    }

    private static Vec3d vector(Vec3 value) {
        return new Vec3d(value.x, value.y, value.z);
    }

    record Target(MinecraftPortal portal, PortalPose.Hit hit) {}
    private record Held(ServerPlayer owner, MinecraftPortal portal, Grip grip) {}

    /** Keep the clicked point under the crosshair even when the user rotates or resizes the aperture. */
    static final class Grip {
        private final double u;
        private final double v;
        private double distance;
        private PortalPose pose;

        Grip(PortalPose pose, PortalPose.Hit hit) {
            this.pose = pose;
            u = hit.u();
            v = hit.v();
            distance = hit.distance();
        }

        void adjust(Action action, int amount) {
            switch (action) {
                case DISTANCE -> distance = Math.clamp(distance + amount * 0.5D, 0.5D, REACH);
                case YAW -> rotate(pose.up(), amount);
                case PITCH -> rotate(pose.right(), amount);
                case ROLL -> rotate(pose.normal(), amount);
                case SIZE -> {
                    double factor = Math.pow(2.0D, amount / 8.0D);
                    double width = pose.width() * factor;
                    double height = pose.height() * factor;
                    if (width >= 0.25D && height >= 0.25D && Math.ceil(width) * Math.ceil(height) <= WandSelectionGeometry.MAX_DRAWN_CELLS) {
                        pose = new PortalPose(pose.center(), pose.rotation(), width, height);
                    }
                }
            }
        }

        private void rotate(Vec3d axis, int steps) {
            Quaternion turn = Quaternion.axisAngleDegrees(axis, 5.0D * steps);
            pose = new PortalPose(pose.center(), turn.multiply(pose.rotation()), pose.width(), pose.height());
        }

        PortalPose follow(Vec3d eye, Vec3d direction) {
            Vec3d target = eye.add(direction.normalize().multiply(distance));
            Vec3d shift = target.subtract(pose.point(u, v));
            return shift.lengthSquared() < 1.0E-18D ? pose
                : new PortalPose(pose.center().add(shift), pose.rotation(), pose.width(), pose.height());
        }
    }
}
