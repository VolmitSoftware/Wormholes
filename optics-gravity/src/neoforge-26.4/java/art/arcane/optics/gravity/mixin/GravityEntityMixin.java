package art.arcane.optics.gravity.mixin;

import art.arcane.optics.crossing.GravityFrame;
import art.arcane.optics.crossing.GravityEase;
import art.arcane.optics.crossing.GravityLedger;
import art.arcane.optics.gravity.GravityCollision;
import art.arcane.optics.gravity.GravityHolder;
import art.arcane.optics.gravity.GravityHooks;
import art.arcane.optics.gravity.GravityPersistence;
import art.arcane.optics.gravity.MinecraftGravity;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Optional;

@Mixin(Entity.class)
public abstract class GravityEntityMixin implements GravityHolder {
    @Unique
    private GravityFrame optics$gravity = GravityFrame.WORLD;
    @Unique
    private GravityLedger optics$gravityLedger = GravityLedger.EMPTY;
    @Unique
    private GravityEase optics$gravityEase = GravityHooks.SETTLED;
    @Shadow
    private boolean onGroundNoBlocks;
    @Shadow
    private void restituteMovementAfterCollisions(BlockPos position, BlockState state, boolean xCollision, boolean zCollision, Vec3 movement) {
        throw new AssertionError();
    }

    @Unique
    private Vec3 optics$requestedMovement;
    @Unique
    private Vec3 optics$resolvedMovement;
    @Unique
    private boolean optics$restituted;

    @Override
    public GravityFrame opticsGravity() {
        return optics$gravity;
    }

    @Override
    public void opticsGravity(GravityFrame frame) {
        optics$gravity = frame;
    }

    @Override
    public GravityLedger opticsGravityLedger() {
        return optics$gravityLedger;
    }

    @Override
    public void opticsGravityLedger(GravityLedger ledger) {
        optics$gravityLedger = ledger;
    }

    @Override
    public GravityEase opticsGravityEase() {
        return optics$gravityEase;
    }

    @Override
    public void opticsGravityEase(GravityEase ease) {
        optics$gravityEase = ease;
    }

    @Inject(method = "saveWithoutId", at = @At("TAIL"))
    private void optics$saveGravity(ValueOutput output, CallbackInfo callback) {
        String saved = GravityHooks.save(optics$gravityLedger);
        if (saved != null) {
            output.putString(GravityPersistence.KEY, saved);
        }
    }

    @Inject(method = "load", at = @At("TAIL"))
    private void optics$loadGravity(ValueInput input, CallbackInfo callback) {
        GravityHooks.load((Entity) (Object) this, input.getStringOr(GravityPersistence.KEY, ""), input.getIntOr(GravityPersistence.LEGACY_KEY, -1));
    }

    @Inject(method = "makeBoundingBox(Lnet/minecraft/world/phys/Vec3;)Lnet/minecraft/world/phys/AABB;", at = @At("HEAD"), cancellable = true)
    private void optics$gravityBounds(Vec3 feet, CallbackInfoReturnable<AABB> callback) {
        if (!opticsGravity().equals(GravityFrame.WORLD)) {
            callback.setReturnValue(MinecraftGravity.bounds((Entity) (Object) this, feet));
        }
    }

    @Inject(method = "getEyePosition()Lnet/minecraft/world/phys/Vec3;", at = @At("HEAD"), cancellable = true)
    private void optics$gravityEye(CallbackInfoReturnable<Vec3> callback) {
        Entity entity = (Entity) (Object) this;
        GravityFrame frame = opticsGravity();
        if (!frame.equals(GravityFrame.WORLD)) {
            callback.setReturnValue(MinecraftGravity.eye(frame, entity.position(), entity.getEyeHeight()));
        }
    }

    @Inject(method = "getEyePosition(F)Lnet/minecraft/world/phys/Vec3;", at = @At("HEAD"), cancellable = true)
    private void optics$gravityEye(float partialTick, CallbackInfoReturnable<Vec3> callback) {
        Entity entity = (Entity) (Object) this;
        GravityFrame frame = opticsGravity();
        if (!frame.equals(GravityFrame.WORLD)) {
            Vec3 feet = new Vec3(Mth.lerp(partialTick, entity.xo, entity.getX()), Mth.lerp(partialTick, entity.yo, entity.getY()),
                Mth.lerp(partialTick, entity.zo, entity.getZ()));
            callback.setReturnValue(MinecraftGravity.eye(frame, feet, entity.getEyeHeight()));
        }
    }

    @ModifyReturnValue(method = "getEyeY", at = @At("RETURN"))
    private double optics$gravityEyeY(double original) {
        Entity entity = (Entity) (Object) this;
        GravityFrame frame = opticsGravity();
        return frame.equals(GravityFrame.WORLD) ? original : MinecraftGravity.eye(frame, entity.position(), entity.getEyeHeight()).y;
    }

    @ModifyReturnValue(method = {"getViewVector", "getLookAngle", "getHeadLookAngle", "getUpVector", "getForward"}, at = @At("RETURN"))
    private Vec3 optics$gravityLook(Vec3 original) {
        GravityFrame frame = opticsGravity();
        return frame.equals(GravityFrame.WORLD) ? original : MinecraftGravity.world(frame, original);
    }

    @ModifyExpressionValue(method = "moveRelative", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;getInputVector(Lnet/minecraft/world/phys/Vec3;FF)Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 optics$gravityInput(Vec3 original) {
        GravityFrame frame = opticsGravity();
        return frame.equals(GravityFrame.WORLD) ? original : MinecraftGravity.world(frame, original);
    }

    @Inject(method = "getOnPos(F)Lnet/minecraft/core/BlockPos;", at = @At("HEAD"), cancellable = true)
    private void optics$gravitySupport(float offset, CallbackInfoReturnable<BlockPos> callback) {
        if (!opticsGravity().equals(GravityFrame.WORLD)) {
            callback.setReturnValue(MinecraftGravity.support((Entity) (Object) this, offset));
        }
    }

    @Inject(method = "checkSupportingBlock", at = @At("HEAD"), cancellable = true)
    private void optics$gravitySupportingBlock(boolean onGround, Vec3 movement, CallbackInfo callback) {
        Entity entity = (Entity) (Object) this;
        GravityFrame frame = opticsGravity();
        if (frame.equals(GravityFrame.WORLD)) {
            return;
        }
        if (!onGround) {
            entity.mainSupportingBlockPos = Optional.empty();
            onGroundNoBlocks = false;
        } else {
            AABB local = MinecraftGravity.transformBox(frame, entity.getBoundingBox(), entity.position(), true);
            AABB face = new AABB(local.minX, local.minY - 1.0E-6D, local.minZ, local.maxX, local.minY, local.maxZ);
            AABB world = MinecraftGravity.transformBox(frame, face, Vec3.ZERO, false).move(entity.position());
            entity.mainSupportingBlockPos = entity.level().findSupportingBlock(entity, world);
            onGroundNoBlocks = entity.mainSupportingBlockPos.isEmpty();
        }
        callback.cancel();
    }

    @Inject(method = "collide", at = @At("HEAD"), cancellable = true)
    private void optics$gravityCollision(Vec3 movement, CallbackInfoReturnable<Vec3> callback) {
        GravityFrame frame = opticsGravity();
        if (!frame.equals(GravityFrame.WORLD)) {
            callback.setReturnValue(GravityCollision.collide((Entity) (Object) this, frame, movement));
        }
    }

    @WrapOperation(method = "move", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;collide(Lnet/minecraft/world/phys/Vec3;)Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 optics$rememberMovement(Entity entity, Vec3 movement, Operation<Vec3> original) {
        Vec3 resolved = original.call(entity, movement);
        if (!opticsGravity().equals(GravityFrame.WORLD)) {
            optics$requestedMovement = movement;
            optics$resolvedMovement = resolved;
            optics$restituted = false;
        }
        return resolved;
    }

    @WrapOperation(method = "move", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;setOnGroundWithMovement(ZZLnet/minecraft/world/phys/Vec3;)V"))
    private void optics$gravityGround(Entity entity, boolean grounded, boolean horizontalCollision, Vec3 movement, Operation<Void> original) {
        GravityFrame frame = opticsGravity();
        if (frame.equals(GravityFrame.WORLD) || optics$requestedMovement == null) {
            original.call(entity, grounded, horizontalCollision, movement);
        } else {
            optics$collisionFlags(entity, frame);
            original.call(entity, entity.verticalCollisionBelow, entity.horizontalCollision, movement);
        }
    }

    // The fall distance is the sum of the tick's movement heights (to.y - from.y); each height is read along the frame's up.
    @WrapOperation(method = "applyEffectsFromBlocks(Ljava/util/List;Z)V",
        at = @At(value = "FIELD", target = "Lnet/minecraft/world/phys/Vec3;y:D", opcode = Opcodes.GETFIELD))
    private double optics$gravityFallHeight(Vec3 position, Operation<Double> original) {
        GravityFrame frame = opticsGravity();
        return frame.equals(GravityFrame.WORLD) ? original.call(position) : MinecraftGravity.local(frame, position).y;
    }

    @Inject(method = "restituteMovementAfterCollisions(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;ZZLnet/minecraft/world/phys/Vec3;)V", at = @At("HEAD"))
    private void optics$gravityRestitution(CallbackInfo callback) {
        GravityFrame frame = opticsGravity();
        if (!frame.equals(GravityFrame.WORLD)) {
            optics$collisionFlags((Entity) (Object) this, frame);
            optics$restituted = true;
        }
    }

    @ModifyVariable(method = "restituteMovementAfterCollisions(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;ZZLnet/minecraft/world/phys/Vec3;)V", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private boolean optics$gravityRestitutionX(boolean original) {
        GravityFrame frame = opticsGravity();
        if (frame.equals(GravityFrame.WORLD)) {
            return original;
        }
        return !Mth.equal(MinecraftGravity.local(frame, optics$requestedMovement).x, MinecraftGravity.local(frame, optics$resolvedMovement).x);
    }

    @ModifyVariable(method = "restituteMovementAfterCollisions(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;ZZLnet/minecraft/world/phys/Vec3;)V", at = @At("HEAD"), argsOnly = true, ordinal = 1)
    private boolean optics$gravityRestitutionZ(boolean original) {
        GravityFrame frame = opticsGravity();
        if (frame.equals(GravityFrame.WORLD)) {
            return original;
        }
        return !Mth.equal(MinecraftGravity.local(frame, optics$requestedMovement).z, MinecraftGravity.local(frame, optics$resolvedMovement).z);
    }

    @ModifyVariable(method = "restituteMovementAfterCollisions(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;ZZLnet/minecraft/world/phys/Vec3;)V", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private Vec3 optics$gravityRestitutionMovement(Vec3 original) {
        GravityFrame frame = opticsGravity();
        return frame.equals(GravityFrame.WORLD) ? original : MinecraftGravity.local(frame, optics$resolvedMovement);
    }

    @Inject(method = "move", at = @At("HEAD"))
    private void optics$beginMovement(MoverType type, Vec3 movement, CallbackInfo callback) {
        optics$requestedMovement = null;
        optics$resolvedMovement = null;
        optics$restituted = false;
    }

    @ModifyExpressionValue(method = "restituteMovementAfterCollisions(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;ZZLnet/minecraft/world/phys/Vec3;)V", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;getDeltaMovement()Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 optics$localVelocity(Vec3 original) {
        GravityFrame frame = opticsGravity();
        return frame.equals(GravityFrame.WORLD) ? original : MinecraftGravity.local(frame, original);
    }

    @WrapOperation(method = "restituteMovementAfterCollisions(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;ZZLnet/minecraft/world/phys/Vec3;)V", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;setDeltaMovement(Lnet/minecraft/world/phys/Vec3;)V"))
    private void optics$worldVelocity(Entity entity, Vec3 velocity, Operation<Void> original) {
        GravityFrame frame = opticsGravity();
        original.call(entity, frame.equals(GravityFrame.WORLD) ? velocity : MinecraftGravity.world(frame, velocity));
    }

    @WrapOperation(method = "applyGravity", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;addDeltaMovement(DDD)V"))
    private void optics$worldGravity(Entity entity, double x, double y, double z, Operation<Void> original) {
        GravityFrame frame = opticsGravity();
        if (frame.equals(GravityFrame.WORLD)) {
            original.call(entity, x, y, z);
        } else {
            Vec3 world = MinecraftGravity.world(frame, new Vec3(x, y, z));
            original.call(entity, world.x, world.y, world.z);
        }
    }

    @WrapOperation(method = "move", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/Vec3;multiply(DDD)Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 optics$gravityBlockDrag(Vec3 velocity, double x, double y, double z, Operation<Vec3> original) {
        GravityFrame frame = opticsGravity();
        return frame.equals(GravityFrame.WORLD) ? original.call(velocity, x, y, z)
            : MinecraftGravity.world(frame, MinecraftGravity.local(frame, velocity).multiply(x, y, z));
    }

    @Inject(method = "move", at = @At("TAIL"))
    private void optics$gravityMovementComplete(MoverType type, Vec3 movement, CallbackInfo callback) {
        Entity entity = (Entity) (Object) this;
        GravityFrame frame = opticsGravity();
        if (frame.equals(GravityFrame.WORLD) || entity.noPhysics || optics$requestedMovement == null) {
            return;
        }
        optics$collisionFlags(entity, frame);
        entity.setOnGroundWithMovement(entity.verticalCollisionBelow, entity.horizontalCollision, optics$resolvedMovement);
        if (!optics$restituted && (entity.verticalCollision || entity.horizontalCollision)) {
            Vec3 requested = MinecraftGravity.local(frame, optics$requestedMovement);
            Vec3 resolved = MinecraftGravity.local(frame, optics$resolvedMovement);
            BlockPos support = entity.getOnPosLegacy();
            restituteMovementAfterCollisions(support, entity.level().getBlockState(support), !Mth.equal(requested.x, resolved.x),
                !Mth.equal(requested.z, resolved.z), resolved);
        }
        optics$requestedMovement = null;
        optics$resolvedMovement = null;
    }

    @WrapOperation(method = "updateFallDistanceAndCheckFallDamageForClientControlledEntity", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/Entity;checkSupportingBlock(ZLnet/minecraft/world/phys/Vec3;)V"))
    private void optics$gravityServerGround(Entity entity, boolean grounded, Vec3 movement, Operation<Void> original) {
        if (opticsGravity().equals(GravityFrame.WORLD)) {
            original.call(entity, grounded, movement);
        } else {
            entity.setOnGroundWithMovement(grounded, entity.horizontalCollision, movement);
        }
    }

    @WrapOperation(method = "updateFallDistanceAndCheckFallDamageForClientControlledEntity", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/Entity;updateFallDistanceAndCheckFallDamage(DZLnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/BlockPos;)V"))
    private void optics$gravityServerFall(Entity entity, double amount, boolean grounded, BlockState state, BlockPos position,
                                          Operation<Void> original, @Local(argsOnly = true) Vec3 movement) {
        GravityFrame frame = opticsGravity();
        original.call(entity, frame.equals(GravityFrame.WORLD) ? amount : MinecraftGravity.local(frame, movement).y, grounded, state, position);
    }

    @Unique
    private void optics$collisionFlags(Entity entity, GravityFrame frame) {
        Vec3 requested = MinecraftGravity.local(frame, optics$requestedMovement);
        Vec3 resolved = MinecraftGravity.local(frame, optics$resolvedMovement);
        entity.horizontalCollision = !Mth.equal(requested.x, resolved.x) || !Mth.equal(requested.z, resolved.z);
        entity.verticalCollision = requested.y != resolved.y;
        entity.verticalCollisionBelow = entity.verticalCollision && requested.y < 0.0D;
    }
}
