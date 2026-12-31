package art.arcane.wormholes.modded.client;

import art.arcane.optics.math.Angles;
import art.arcane.wormholes.modded.mixin.client.CameraPoseAccess;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

/** The camera as this Minecraft version offers it to {@link CrossingFrame}. */
final class CrossingCamera {
    private static final double SMALLEST_SPREAD = 0.1D;

    private CrossingCamera() {
    }

    static Entity entity(Camera camera) {
        return camera.entity();
    }

    static Vec3 position(Camera camera) {
        return camera.position();
    }

    static Angles.Look look(Camera camera) {
        return new Angles.Look(camera.yRot(), camera.xRot());
    }

    static Quaternionf orientation(Camera camera) {
        return new Quaternionf(camera.rotation());
    }

    static String dimension(ClientLevel level) {
        return level.dimension().identifier().toString();
    }

    /** Rebuilds what the camera derives from its pose. */
    static void moved(Camera camera) {
        ((CameraPoseAccess) camera).wormholes$cullFrustum();
    }

    /** How far around its line the third person camera has to stay clear of blocks. */
    static double spread(Camera camera) {
        float fov = Math.max(camera.getFov(), Minecraft.getInstance().options.fov().get());
        return Math.max(SMALLEST_SPREAD, camera.getNearPlane(fov).getTopLeft().length());
    }

    /** The third person distance when nothing is in the way. A large mount moves the camera further back. */
    static double reach(LocalPlayer player) {
        double reach = reach((LivingEntity) player);
        return player.isPassenger() && player.getVehicle() instanceof LivingEntity mount ? Math.max(reach, reach(mount)) : reach;
    }

    private static double reach(LivingEntity entity) {
        return entity.getScale() * entity.getAttributeValue(Attributes.CAMERA_DISTANCE);
    }
}
