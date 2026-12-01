package art.arcane.optics.gravity;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.RelativeMovement;
import net.minecraft.world.phys.Vec3;

import java.util.EnumSet;

final class GravityMotion {
    private GravityMotion() {
    }

    static void moveTo(Entity entity, Vec3 feet) {
        if (entity instanceof ServerPlayer player && player.connection != null) {
            player.connection.teleport(feet.x, feet.y, feet.z, 0.0F, 0.0F, EnumSet.of(RelativeMovement.X_ROT, RelativeMovement.Y_ROT));
        } else {
            entity.setPos(feet);
        }
    }
}
