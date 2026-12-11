package art.arcane.optics.gravity.mixin;

import art.arcane.optics.crossing.GravityFrame;
import art.arcane.optics.gravity.MinecraftGravity;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.fluids.FluidType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(LivingEntity.class)
public abstract class GravityLivingEntityMixin {
    @WrapOperation(method = "wouldNotSuffocateAtTargetPose", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/EntityDimensions;makeBoundingBox(Lnet/minecraft/world/phys/Vec3;)Lnet/minecraft/world/phys/AABB;"))
    private AABB optics$gravityPoseBounds(EntityDimensions dimensions, Vec3 feet, Operation<AABB> original) {
        GravityFrame frame = MinecraftGravity.frame((LivingEntity) (Object) this);
        return frame.equals(GravityFrame.WORLD) ? original.call(dimensions, feet) : MinecraftGravity.bounds(frame, dimensions, feet);
    }

    @ModifyExpressionValue(method = {"aiStep", "jumpFromGround", "getEffectiveGravity", "travelFlying",
        "travelInAir", "travelInFluid(Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/level/material/FluidState;)V",
        "travelInWater", "travelInLava", "jumpInLiquid", "jumpOutOfFluid", "travelFallFlying",
        "handleRelativeFrictionAndCalculateMovement"},
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;getDeltaMovement()Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 optics$localVelocity(Vec3 original) {
        GravityFrame frame = MinecraftGravity.frame((LivingEntity) (Object) this);
        return frame.equals(GravityFrame.WORLD) ? original : MinecraftGravity.local(frame, original);
    }

    @WrapOperation(method = {"aiStep", "travelFlying", "travelInAir", "travelInWater", "travelInLava", "jumpInLiquid",
        "travelFallFlying", "handleRelativeFrictionAndCalculateMovement"},
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;setDeltaMovement(Lnet/minecraft/world/phys/Vec3;)V"))
    private void optics$worldVelocity(LivingEntity entity, Vec3 velocity, Operation<Void> original) {
        GravityFrame frame = MinecraftGravity.frame(entity);
        original.call(entity, frame.equals(GravityFrame.WORLD) ? velocity : MinecraftGravity.world(frame, velocity));
    }

    @WrapOperation(method = {"aiStep", "jumpFromGround", "travelInAir", "jumpOutOfFluid"},
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;setDeltaMovement(DDD)V"))
    private void optics$worldVelocity(LivingEntity entity, double x, double y, double z, Operation<Void> original) {
        GravityFrame frame = MinecraftGravity.frame(entity);
        if (frame.equals(GravityFrame.WORLD)) {
            original.call(entity, x, y, z);
        } else {
            Vec3 world = MinecraftGravity.world(frame, new Vec3(x, y, z));
            original.call(entity, world.x, world.y, world.z);
        }
    }

    @WrapOperation(method = "travelInLava",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;addDeltaMovement(DDD)V"))
    private void optics$worldImpulse(LivingEntity entity, double x, double y, double z, Operation<Void> original) {
        GravityFrame frame = MinecraftGravity.frame(entity);
        if (frame.equals(GravityFrame.WORLD)) {
            original.call(entity, x, y, z);
        } else {
            Vec3 world = MinecraftGravity.world(frame, new Vec3(x, y, z));
            original.call(entity, world.x, world.y, world.z);
        }
    }

    @WrapOperation(method = "goDownInWater", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;sinkInFluid(Lnet/minecraftforge/fluids/FluidType;)V"))
    private void optics$worldSink(LivingEntity entity, FluidType type, Operation<Void> original) {
        GravityFrame frame = MinecraftGravity.frame(entity);
        if (frame.equals(GravityFrame.WORLD)) {
            original.call(entity, type);
            return;
        }
        Vec3 before = entity.getDeltaMovement();
        original.call(entity, type);
        entity.setDeltaMovement(before.add(MinecraftGravity.world(frame, entity.getDeltaMovement().subtract(before))));
    }

    @WrapOperation(method = "jumpFromGround", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;addDeltaMovement(Lnet/minecraft/world/phys/Vec3;)V"))
    private void optics$worldImpulse(LivingEntity entity, Vec3 velocity, Operation<Void> original) {
        GravityFrame frame = MinecraftGravity.frame(entity);
        original.call(entity, frame.equals(GravityFrame.WORLD) ? velocity : MinecraftGravity.world(frame, velocity));
    }

    @WrapOperation(method = {"travelFlying", "travelInWater", "travelInLava", "travelFallFlying", "handleRelativeFrictionAndCalculateMovement"},
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;move(Lnet/minecraft/world/entity/MoverType;Lnet/minecraft/world/phys/Vec3;)V"))
    private void optics$worldMovement(LivingEntity entity, MoverType type, Vec3 movement, Operation<Void> original) {
        GravityFrame frame = MinecraftGravity.frame(entity);
        original.call(entity, type, frame.equals(GravityFrame.WORLD) ? movement : MinecraftGravity.world(frame, movement));
    }

    @ModifyExpressionValue(method = {"travelFallFlying", "updateFallFlyingMovement"},
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;getLookAngle()Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 optics$localGlidingLook(Vec3 original) {
        GravityFrame frame = MinecraftGravity.frame((LivingEntity) (Object) this);
        return frame.equals(GravityFrame.WORLD) ? original : MinecraftGravity.local(frame, original);
    }

    @ModifyExpressionValue(method = {"travelInFluid(Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/level/material/FluidState;)V", "jumpOutOfFluid"},
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;getY()D"))
    private double optics$localFluidHeight(double original) {
        LivingEntity entity = (LivingEntity) (Object) this;
        GravityFrame frame = MinecraftGravity.frame(entity);
        return frame.equals(GravityFrame.WORLD) ? original : MinecraftGravity.local(frame, entity.position()).y;
    }

    @WrapOperation(method = "jumpOutOfFluid", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;isFree(DDD)Z"))
    private boolean optics$worldFluidEscape(LivingEntity entity, double x, double y, double z, Operation<Boolean> original) {
        GravityFrame frame = MinecraftGravity.frame(entity);
        if (frame.equals(GravityFrame.WORLD)) {
            return original.call(entity, x, y, z);
        }
        Vec3 world = MinecraftGravity.world(frame, new Vec3(x, y, z));
        return original.call(entity, world.x, world.y, world.z);
    }

    @ModifyExpressionValue(method = "calculateEntityAnimation", at = @At(value = "INVOKE", target = "Lnet/minecraft/util/Mth;length(DDD)D"))
    private double optics$gravityWalkDistance(double original, @Local(argsOnly = true) boolean useY) {
        LivingEntity entity = (LivingEntity) (Object) this;
        GravityFrame frame = MinecraftGravity.frame(entity);
        if (useY || frame.equals(GravityFrame.WORLD)) {
            return original;
        }
        Vec3 movement = MinecraftGravity.local(frame, entity.position().subtract(entity.xo, entity.yo, entity.zo));
        return Mth.length(movement.x, movement.z);
    }
}
