package art.arcane.optics.gravity;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.phys.Vec3;

final class GravityMotion {
    private GravityMotion() {
    }

    static void moveTo(Entity entity, Vec3 feet) {
        if (entity instanceof ServerPlayer player && player.connection != null) {
            player.connection.teleport(new PositionMoveRotation(feet, Vec3.ZERO, 0.0F, 0.0F), Relative.union(Relative.ROTATION, Relative.DELTA));
        } else {
            entity.setPos(feet);
        }
    }
}
