package art.arcane.optics.gravity.mixin.client;

import art.arcane.optics.crossing.GravityFrame;
import art.arcane.optics.gravity.client.GravityAutoJump;
import art.arcane.optics.gravity.MinecraftGravity;
import art.arcane.optics.gravity.client.GravitySuffocation;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LocalPlayer.class)
public abstract class GravityLocalPlayerMixin {
    @Shadow
    private int autoJumpTime;
    @Shadow
    private boolean canAutoJump() {
        throw new AssertionError();
    }

    @Unique
    private Vec3 optics$beforeMove;

    @ModifyExpressionValue(method = "onGameModeChanged",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/LocalPlayer;getDeltaMovement()Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 optics$localFlightVelocity(Vec3 original) {
        GravityFrame frame = MinecraftGravity.frame((LocalPlayer) (Object) this);
        return frame.equals(GravityFrame.WORLD) ? original : MinecraftGravity.local(frame, original);
    }

    @WrapOperation(method = "onGameModeChanged",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/LocalPlayer;setDeltaMovement(Lnet/minecraft/world/phys/Vec3;)V"))
    private void optics$worldFlightVelocity(LocalPlayer player, Vec3 velocity, Operation<Void> original) {
        GravityFrame frame = MinecraftGravity.frame(player);
        original.call(player, frame.equals(GravityFrame.WORLD) ? velocity : MinecraftGravity.world(frame, velocity));
    }

    @WrapOperation(method = "aiStep",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/LocalPlayer;addDeltaMovement(DDD)V"))
    private void optics$worldFlightImpulse(LocalPlayer player, double x, double y, double z, Operation<Void> original) {
        GravityFrame frame = MinecraftGravity.frame(player);
        if (frame.equals(GravityFrame.WORLD)) {
            original.call(player, x, y, z);
        } else {
            Vec3 world = MinecraftGravity.world(frame, new Vec3(x, y, z));
            original.call(player, world.x, world.y, world.z);
        }
    }

    @WrapOperation(method = "aiStep",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/LocalPlayer;goDownInLiquid(Lnet/minecraft/world/level/material/Fluid;)V"))
    private void optics$worldSink(LocalPlayer player, Fluid fluid, Operation<Void> original) {
        GravityFrame frame = MinecraftGravity.frame(player);
        if (frame.equals(GravityFrame.WORLD) || fluid == Fluids.WATER) {
            original.call(player, fluid);
            return;
        }
        Vec3 before = player.getDeltaMovement();
        original.call(player, fluid);
        player.setDeltaMovement(before.add(MinecraftGravity.world(frame, player.getDeltaMovement().subtract(before))));
    }

    @WrapOperation(method = "aiStep",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/LocalPlayer;moveTowardsClosestSpace(DD)V"))
    private void optics$gravitySuffocation(LocalPlayer player, double x, double z, Operation<Void> original) {
        if (MinecraftGravity.frame(player).equals(GravityFrame.WORLD)) {
            original.call(player, x, z);
        } else {
            GravitySuffocation.push(player, x - player.getX(), z - player.getZ());
        }
    }

    @Inject(method = "move", at = @At("HEAD"))
    private void optics$beforeMove(MoverType type, Vec3 movement, CallbackInfo callback) {
        LocalPlayer player = (LocalPlayer) (Object) this;
        optics$beforeMove = MinecraftGravity.frame(player).equals(GravityFrame.WORLD) ? null : player.position();
    }

    @WrapOperation(method = "move", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/LocalPlayer;updateAutoJump(FF)V"))
    private void optics$gravityAutoJumpMovement(LocalPlayer player, float x, float z, Operation<Void> original) {
        if (optics$beforeMove == null) {
            original.call(player, x, z);
        } else {
            Vec3 movement = MinecraftGravity.local(MinecraftGravity.frame(player), player.position().subtract(optics$beforeMove));
            original.call(player, (float) movement.x, (float) movement.z);
        }
    }

    @WrapOperation(method = "move", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/LocalPlayer;addWalkedDistance(F)V"))
    private void optics$gravityWalkedDistance(LocalPlayer player, float amount, Operation<Void> original) {
        if (optics$beforeMove == null) {
            original.call(player, amount);
        } else {
            Vec3 movement = MinecraftGravity.local(MinecraftGravity.frame(player), player.position().subtract(optics$beforeMove));
            original.call(player, (float) movement.horizontalDistance() * 0.6F);
        }
    }

    @Inject(method = "updateAutoJump", at = @At("HEAD"), cancellable = true)
    private void optics$gravityAutoJump(float x, float z, CallbackInfo callback) {
        LocalPlayer player = (LocalPlayer) (Object) this;
        if (!MinecraftGravity.frame(player).equals(GravityFrame.WORLD)) {
            if (canAutoJump() && GravityAutoJump.shouldJump(player, x, z)) {
                autoJumpTime = 1;
            }
            callback.cancel();
        }
    }

    @ModifyVariable(method = "isHorizontalCollisionMinor", at = @At("HEAD"), argsOnly = true)
    private Vec3 optics$localCollisionMovement(Vec3 movement) {
        GravityFrame frame = MinecraftGravity.frame((LocalPlayer) (Object) this);
        return frame.equals(GravityFrame.WORLD) ? movement : MinecraftGravity.local(frame, movement);
    }
}
