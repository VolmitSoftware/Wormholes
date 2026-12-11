package art.arcane.optics.gravity.mixin.client;

import art.arcane.optics.gravity.client.GravityClient;
import net.minecraft.client.Camera;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;

@Mixin(Camera.class)
public abstract class GravityCameraMixin {
    @Shadow private Entity entity;
    @Shadow private float eyeHeight;
    @Shadow private float eyeHeightOld;
    @Shadow private int matrixPropertiesDirty;
    @Shadow @Final private Quaternionf rotation;
    @Shadow @Final private Vector3f forwards;
    @Shadow @Final private Vector3f up;
    @Shadow @Final private Vector3f left;
    @Unique private boolean optics$aligning;
    @Unique private float optics$partialTicks;

    @Inject(method = "alignWithEntity", at = @At("HEAD"))
    private void optics$beginGravityAlignment(float partialTicks, CallbackInfo callback) {
        optics$aligning = true;
        optics$partialTicks = partialTicks;
    }

    @Inject(method = "alignWithEntity", at = @At("RETURN"))
    private void optics$endGravityAlignment(float partialTicks, CallbackInfo callback) {
        optics$aligning = false;
    }

    @Inject(method = "setRotation(FFF)V", at = @At("TAIL"))
    private void optics$gravityRotation(float yaw, float pitch, float roll, CallbackInfo callback) {
        if (!optics$aligning || entity == null) {
            return;
        }
        Quaternionf frame = GravityClient.rotation(entity, optics$partialTicks);
        if (frame == null) {
            return;
        }
        Quaternionf local = new Quaternionf().rotationYXZ((float) Math.PI - (float) Math.toRadians(yaw), -(float) Math.toRadians(pitch), -(float) Math.toRadians(roll));
        rotation.set(frame.mul(local));
        forwards.set(0.0F, 0.0F, -1.0F).rotate(rotation);
        up.set(0.0F, 1.0F, 0.0F).rotate(rotation);
        left.set(-1.0F, 0.0F, 0.0F).rotate(rotation);
        matrixPropertiesDirty |= 3;
    }

    @ModifyArgs(method = "alignWithEntity", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Camera;setPosition(DDD)V"))
    private void optics$gravityEyePosition(Args arguments) {
        Vec3 position = optics$eyePosition(new Vec3(arguments.get(0), arguments.get(1), arguments.get(2)));
        arguments.set(0, position.x);
        arguments.set(1, position.y);
        arguments.set(2, position.z);
    }

    @ModifyArg(method = "alignWithEntity", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Camera;setPosition(Lnet/minecraft/world/phys/Vec3;)V"), index = 0)
    private Vec3 optics$gravityMountedEyePosition(Vec3 position) {
        return optics$eyePosition(position);
    }

    @Unique
    private Vec3 optics$eyePosition(Vec3 position) {
        if (entity == null) {
            return position;
        }
        Quaternionf frame = GravityClient.rotation(entity, optics$partialTicks);
        if (frame == null) {
            return position;
        }
        double height = Mth.lerp(optics$partialTicks, eyeHeightOld, eyeHeight);
        Vector3f eyeUp = frame.transform(new Vector3f(0.0F, 1.0F, 0.0F));
        return position.add(height * eyeUp.x(), height * (eyeUp.y() - 1.0F), height * eyeUp.z());
    }
}
