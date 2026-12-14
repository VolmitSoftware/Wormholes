package art.arcane.wormholes.modded;

import art.arcane.optics.math.Vec3d;
import art.arcane.wormholes.localization.WormholesMessages;
import art.arcane.wormholes.menu.portal.PortalRoutes;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.Optional;

final class MinecraftPortalInteractions {
    private MinecraftPortalInteractions() { }

    static boolean wand(WormholesModRuntime runtime, ServerPlayer player, InteractionHand hand) {
        if (hand != InteractionHand.MAIN_HAND || !MinecraftPortalTools.isWand(player.getMainHandItem())) {
            return false;
        }
        MinecraftPortal portal = lookingAt(runtime, player);
        if (portal == null) {
            return false;
        }
        runtime.menus().open(player.getUUID(), PortalRoutes.home(portal.getId()));
        return true;
    }

    static boolean frame(WormholesModRuntime runtime, ServerPlayer player, InteractionHand hand, BlockPos position) {
        if (!player.isShiftKeyDown() || !player.getMainHandItem().isEmpty()
            || player.getEyePosition().distanceToSqr(Vec3.atCenterOf(position)) > ServerGamePacketListenerImpl.MAX_INTERACTION_DISTANCE) {
            return false;
        }
        for (MinecraftPortal portal : runtime.portals().snapshot()) {
            if (runtime.portals().resolveLevel(portal) == player.level()
                && !portal.hasPose() && portal.getBuiltGeometry().containsOrAdjoinsBlock(position.getX(), position.getY(), position.getZ())
                && runtime.portals().canManage(player, portal)) {
                if (hand == InteractionHand.MAIN_HAND) {
                    runtime.menus().open(player.getUUID(), PortalRoutes.home(portal.getId()));
                }
                return true;
            }
        }
        return false;
    }

    static int skin(WormholesModRuntime runtime, ServerPlayer player, boolean clear) {
        String skin = "";
        if (!clear) {
            var held = player.getOffhandItem();
            if (held.isEmpty() || !(held.getItem() instanceof BlockItem block) || MinecraftPortalTools.isPortalTool(held)) {
                MinecraftMenuText.notice(player, MinecraftMenuText.text(player, WormholesMessages.COMMAND_SKIN_OFFHAND, java.util.Map.of()));
                return 0;
            }
            skin = BlockStateParser.serialize(block.getBlock().defaultBlockState());
        }
        MinecraftPortal portal = lookingAt(runtime, player);
        if (portal == null) {
            MinecraftMenuText.notice(player, MinecraftMenuText.text(player, WormholesMessages.COMMAND_SKIN_TARGET, java.util.Map.of()));
            return 0;
        }
        return runtime.portalMenuHost().applySurfaceSkin(player, portal, skin) ? 1 : 0;
    }

    private static MinecraftPortal lookingAt(WormholesModRuntime runtime, ServerPlayer player) {
        Vec3 eye = player.getEyePosition();
        Vec3 end = eye.add(player.getLookAngle().scale(16));
        BlockHitResult obstacle = player.level().clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
        double closest = obstacle.getType() == HitResult.Type.MISS ? 256.0 : eye.distanceToSqr(obstacle.getLocation()) + 0.0001;
        MinecraftPortal selected = null;
        for (MinecraftPortal portal : runtime.portals().snapshot()) {
            if (portal.hasPose()) {
                if (runtime.portals().resolveLevel(portal) == player.level()) {
                    var hit = portal.pose().pick(new Vec3d(eye.x, eye.y, eye.z),
                        new Vec3d(end.x - eye.x, end.y - eye.y, end.z - eye.z), Math.sqrt(closest), portal::containsPose);
                    if (hit != null) {
                        closest = hit.distance() * hit.distance();
                        selected = portal;
                    }
                }
                continue;
            }
            Vec3d center = portal.getGeometry().getApertureCenter();
            if (runtime.portals().resolveLevel(portal) != player.level()
                || player.position().distanceToSqr(center.x(), center.y(), center.z()) >= 64) {
                continue;
            }
            for (Vec3d cell : portal.getGeometry().getBlockPositions()) {
                AABB bounds = new AABB(cell.blockX(), cell.blockY(), cell.blockZ(),
                    cell.blockX() + 1, cell.blockY() + 1, cell.blockZ() + 1);
                Optional<Vec3> hit = bounds.clip(eye, end);
                double distance = bounds.contains(eye) ? 0 : hit.map(eye::distanceToSqr).orElse(Double.POSITIVE_INFINITY);
                if (distance < closest) {
                    closest = distance;
                    selected = portal;
                }
            }
        }
        return selected;
    }
}
