package art.arcane.optics.gravity.client;

import art.arcane.optics.crossing.GravityFrame;
import art.arcane.optics.gravity.MinecraftGravity;
import net.minecraft.world.phys.Vec3;

/**
 * The in-wall overlay samples eight points at (feet x, eye y, feet z) plus small offsets. In a turned frame the feet sit
 * against the support block, so the samples are moved around the eye and their offsets turned into the frame.
 */
public final class GravityViewProbe {
    private GravityViewProbe() {
    }

    /**
     * The world sample for a vanilla sample {@code (x, y, z)} taken around {@code (feet.x, eyeY, feet.z)}.
     */
    public static Vec3 point(GravityFrame frame, Vec3 feet, double eyeY, Vec3 eye, double x, double y, double z) {
        Vec3 offset = new Vec3(x - feet.x, y - eyeY, z - feet.z);
        return eye.add(MinecraftGravity.world(frame, offset));
    }
}
