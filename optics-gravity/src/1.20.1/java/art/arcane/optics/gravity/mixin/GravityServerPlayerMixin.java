package art.arcane.optics.gravity.mixin;

import art.arcane.optics.crossing.GravityEase;
import art.arcane.optics.crossing.GravityFrame;
import art.arcane.optics.gravity.GravityHooks;
import art.arcane.optics.gravity.GravitySelf;
import art.arcane.optics.gravity.MinecraftGravity;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerPlayer.class)
public abstract class GravityServerPlayerMixin implements GravitySelf {
    @Unique
    private GravityEase optics$sentGravity = GravityHooks.SETTLED;
    @Unique
    private Vec3 optics$fallMovement = Vec3.ZERO;

    @Override
    public GravityEase opticsSentGravity() {
        return optics$sentGravity;
    }

    @Override
    public void opticsSentGravity(GravityEase ease) {
        optics$sentGravity = ease;
    }

    @Inject(method = "restoreFrom", at = @At("TAIL"))
    private void optics$respawnGravity(ServerPlayer previous, boolean alive, CallbackInfo callback) {
        GravityHooks.respawn((ServerPlayer) (Object) this, previous, alive);
    }

    @Inject(method = "tick", at = @At("HEAD"))
    private void optics$syncOwnGravity(CallbackInfo callback) {
        GravityHooks.tick((ServerPlayer) (Object) this);
    }

    @Inject(method = "doCheckFallDamage", at = @At("HEAD"))
    private void optics$gravityFallMovement(double x, double y, double z, boolean grounded, CallbackInfo callback) {
        optics$fallMovement = new Vec3(x, y, z);
    }

    @ModifyArg(method = "doCheckFallDamage", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/player/Player;checkFallDamage(DZLnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/BlockPos;)V"), index = 0)
    private double optics$gravityServerFall(double amount) {
        GravityFrame frame = MinecraftGravity.frame((ServerPlayer) (Object) this);
        return frame.equals(GravityFrame.WORLD) ? amount : MinecraftGravity.local(frame, optics$fallMovement).y;
    }
}
