package art.arcane.wormholes.modded.client.render.stencil;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;

/** Whether the player sees themselves in a view. */
final class SelfVisibility {
    private static final double DETACHED_BLOCKS = 1.0D;

    private SelfVisibility() {
    }

    static boolean selfVisible(PortalView.Kind kind, boolean selfReflection) {
        return kind != PortalView.Kind.MIRROR || selfReflection;
    }

    /** A camera this far from the eye no longer looks at the inside of the head. */
    static boolean detached(Vec3 eye, Vec3 camera) {
        return eye.distanceToSqr(camera) > DETACHED_BLOCKS * DETACHED_BLOCKS;
    }

    static boolean shows(PortalView view, LocalPlayer player, ClientLevel destination, Vec3 camera, boolean selfReflection) {
        return selfVisible(view.kind(), selfReflection)
            && (player == null || player.level() != destination || detached(player.getEyePosition(), camera));
    }
}
