package art.arcane.wormholes.modded.client;

import art.arcane.optics.math.Vec3d;
import art.arcane.optics.portal.PortalPose;

/** The placement bounds and a short top marker make a rolled square distinguishable from an upright one. */
public final class PortalGrabOutline {
    private PortalGrabOutline() {}

    @FunctionalInterface
    public interface Lines {
        void line(Vec3d from, Vec3d to, int color);
    }

    static void draw(PortalPose pose, boolean locked, Lines lines) {
        int color = locked ? 0xffffbe2d : 0xff51edff;
        Vec3d a = pose.point(0, 0);
        Vec3d b = pose.point(1, 0);
        Vec3d c = pose.point(1, 1);
        Vec3d d = pose.point(0, 1);
        lines.line(a, b, color);
        lines.line(b, c, color);
        lines.line(c, d, color);
        lines.line(d, a, color);
        double tick = Math.min(0.18, Math.min(pose.width(), pose.height()) * 0.12);
        Vec3d top = pose.point(0.5, 1);
        Vec3d point = top.subtract(pose.up().multiply(tick));
        Vec3d side = pose.right().multiply(tick);
        lines.line(top.subtract(side), point, 0xffffffff);
        lines.line(point, top.add(side), 0xffffffff);
    }
}
