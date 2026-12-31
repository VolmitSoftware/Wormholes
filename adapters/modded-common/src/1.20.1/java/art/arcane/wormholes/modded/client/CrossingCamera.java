package art.arcane.wormholes.modded.client;

import art.arcane.optics.math.Angles;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

/** The camera as this Minecraft version offers it to {@link CrossingFrame}. */
final class CrossingCamera {
    private static final double COLLISION_SPREAD = 0.1D;
    private static final double REACH = 4.0D;

    private CrossingCamera() {
    }

    static Entity entity(Camera camera) {
        return camera.getEntity();
    }

    static Vec3 position(Camera camera) {
        return camera.getPosition();
    }

    static Angles.Look look(Camera camera) {
        return new Angles.Look(camera.getYRot(), camera.getXRot());
    }

    static Quaternionf orientation(Camera camera) {
        return CameraOrientation.of(camera);
    }

    static String dimension(ClientLevel level) {
        return level.dimension().location().toString();
    }

    /** The camera derives nothing from its pose here: the culling frustum is made while the level is drawn. */
    static void moved(Camera camera) {
    }

    /** How far around its line the third person camera has to stay clear of blocks. */
    static double spread(Camera camera) {
        return COLLISION_SPREAD;
    }

    /** The third person distance when nothing is in the way. */
    static double reach(LocalPlayer player) {
        return REACH;
    }
}
