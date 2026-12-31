package art.arcane.wormholes.modded.client;

import art.arcane.optics.frame.Similarity;
import art.arcane.wormholes.modded.client.render.stencil.PortalViews;
import net.minecraft.client.Camera;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Places the third person camera behind an opening, where the blocks of the destination limit how far back it goes. */
final class DetachedCamera {
    private static final int CORNERS = 8;

    private DetachedCamera() {
    }

    static Vec3 place(PortalViews.Crossing through, Camera camera, LocalPlayer player, Vec3 eye, Vec3 position) {
        Similarity toward = through.toward();
        double before = through.surface().signedDistance(ClientTravelMotion.vector(eye));
        double after = through.surface().signedDistance(ClientTravelMotion.vector(position));
        Vec3 start = ClientTravelMotion.point(toward, eye.lerp(position, before / (before - after)));
        Vec3 behind = position.subtract(eye).normalize();
        Vec3 end = ClientTravelMotion.point(toward, eye.add(behind.scale(CrossingCamera.reach(player))));
        Vec3 line = end.subtract(start);
        double length = line.length();
        double free = length;
        double spread = CrossingCamera.spread(camera);
        for (int corner = 0; corner < CORNERS && free > 0.0D; corner++) {
            Vec3 offset = new Vec3(side(corner) * spread, side(corner >> 1) * spread, side(corner >> 2) * spread);
            Vec3 from = start.add(offset);
            Vec3 to = from.add(line.scale(free / length));
            BlockHitResult hit = through.level().clip(new ClipContext(visible(through, from, to), to, ClipContext.Block.VISUAL,
                ClipContext.Fluid.NONE, player));
            if (hit.getType() != HitResult.Type.MISS) {
                free = Math.min(free, hit.getLocation().distanceTo(from));
            }
        }
        return free == length ? end : start.add(line.scale(free / length));
    }

    private static int side(int bits) {
        return (bits & 1) * 2 - 1;
    }

    /** A corner behind the opening starts on its plane, so the wall the portal stands in does not hold the camera. */
    private static Vec3 visible(PortalViews.Crossing through, Vec3 from, Vec3 to) {
        Similarity back = through.toward().inverse();
        double before = through.surface().signedDistance(ClientTravelMotion.vector(ClientTravelMotion.point(back, from)));
        double after = through.surface().signedDistance(ClientTravelMotion.vector(ClientTravelMotion.point(back, to)));
        return before > 0.0D && after < 0.0D ? from.lerp(to, before / (before - after)) : from;
    }
}
