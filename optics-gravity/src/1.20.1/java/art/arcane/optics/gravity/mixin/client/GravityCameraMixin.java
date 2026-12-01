package art.arcane.optics.gravity.mixin.client;

import art.arcane.optics.gravity.client.GravityCameraState;
import art.arcane.optics.gravity.client.GravityClient;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.Camera;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Camera.class)
public abstract class GravityCameraMixin implements GravityCameraState {
    @Unique private static final float HALF_TURN = (float) Math.PI;
    @Shadow private Entity entity;
    @Shadow private float eyeHeight;
    @Shadow private float eyeHeightOld;
    @Shadow @Final private Quaternionf rotation;
    @Shadow @Final private Vector3f forwards;
    @Shadow @Final private Vector3f up;
    @Shadow @Final private Vector3f left;
    @Unique private boolean optics$aligning;
    @Unique private boolean optics$oriented;
    @Unique private float optics$partialTicks;

    @Inject(method = "setup", at = @At("HEAD"))
    private void optics$beginGravityAlignment(BlockGetter level, Entity entity, boolean detached, boolean mirrored, float partialTicks,
                                              CallbackInfo callback) {
        optics$aligning = true;
        optics$partialTicks = partialTicks;
    }

    @Inject(method = "setup", at = @At("RETURN"))
    private void optics$endGravityAlignment(BlockGetter level, Entity entity, boolean detached, boolean mirrored, float partialTicks,
                                            CallbackInfo callback) {
        optics$aligning = false;
    }

    @Inject(method = "setRotation", at = @At("HEAD"))
    private void optics$plainRotation(float yaw, float pitch, CallbackInfo callback) {
        optics$oriented = false;
    }

    @Inject(method = "setRotation", at = @At("TAIL"))
    private void optics$gravityRotation(float yaw, float pitch, CallbackInfo callback) {
        if (!optics$aligning || entity == null) {
            return;
        }
        Quaternionf frame = GravityClient.rotation(entity, optics$partialTicks);
        if (frame == null) {
            return;
        }
        Quaternionf local = new Quaternionf().rotationYXZ(HALF_TURN - (float) Math.toRadians(yaw), -(float) Math.toRadians(pitch), 0.0F);
        rotation.set(frame.mul(local).rotateY(HALF_TURN));
        forwards.set(0.0F, 0.0F, 1.0F).rotate(rotation);
        up.set(0.0F, 1.0F, 0.0F).rotate(rotation);
        left.set(1.0F, 0.0F, 0.0F).rotate(rotation);
        optics$oriented = true;
    }

    // WrapOperation rather than ModifyArgs: Forge's launcher cannot load ModifyArgs' synthetic Args classes.
    @WrapOperation(method = "setup", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Camera;setPosition(DDD)V"))
    private void optics$gravityEyePosition(Camera camera, double x, double y, double z, Operation<Void> original) {
        Vec3 position = optics$eyePosition(new Vec3(x, y, z));
        original.call(camera, position.x, position.y, position.z);
    }

    @Override
    public boolean opticsOriented() {
        return optics$oriented;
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
