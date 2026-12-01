package art.arcane.optics.gravity.mixin;

import art.arcane.optics.crossing.GravityFrame;
import art.arcane.optics.gravity.MinecraftGravity;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(ServerGamePacketListenerImpl.class)
public abstract class GravityServerMovementMixin {
    @Shadow
    public ServerPlayer player;

    // 1.21.1 ships without local variable names: boolean 1 is the moved-upwards flag (boolean 0 is the elytra flag)
    // and doubles 6-8 the move deltas. The floating check needs no hook: vanilla zeroes its vertical delta after the
    // move and reads the frame-aware verticalCollisionBelow. Forge patches this method, so the hook is optional.
    @ModifyVariable(method = "handleMovePlayer", at = @At("STORE"), ordinal = 1, require = 0)
    private boolean optics$gravityJump(boolean original, @Local(ordinal = 6) double x,
                                          @Local(ordinal = 7) double y, @Local(ordinal = 8) double z) {
        GravityFrame frame = MinecraftGravity.frame(player);
        return frame.equals(GravityFrame.WORLD) ? original : MinecraftGravity.local(frame, new Vec3(x, y, z)).y > 0.0D;
    }

    @WrapOperation(method = "noBlocksAround", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/AABB;expandTowards(DDD)Lnet/minecraft/world/phys/AABB;"))
    private AABB optics$gravitySupportArea(AABB box, double x, double y, double z, Operation<AABB> original,
                                              @Local(argsOnly = true) Entity entity) {
        GravityFrame frame = MinecraftGravity.frame(entity);
        if (frame.equals(GravityFrame.WORLD)) {
            return original.call(box, x, y, z);
        }
        Vec3 extension = MinecraftGravity.world(frame, new Vec3(x, y, z));
        return original.call(box, extension.x, extension.y, extension.z);
    }
}
