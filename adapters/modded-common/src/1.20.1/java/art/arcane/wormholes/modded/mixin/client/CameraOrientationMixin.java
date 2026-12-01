package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.CameraOrientation;
import art.arcane.wormholes.modded.client.CameraOrientationAccess;
import net.minecraft.client.Camera;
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
public abstract class CameraOrientationMixin implements CameraOrientationAccess, CameraOrientation.Holder {
    @Shadow @Final private Quaternionf rotation;
    @Shadow @Final private Vector3f forwards;
    @Shadow @Final private Vector3f up;
    @Shadow @Final private Vector3f left;
    @Unique private boolean wormholes$oriented;

    @Inject(method = "setRotation", at = @At("HEAD"))
    private void wormholes$plainRotation(float yaw, float pitch, CallbackInfo callback) {
        wormholes$oriented = false;
    }

    @Override
    public void wormholes$orientation(Quaternionf orientation) {
        rotation.set(CameraOrientation.stored(orientation));
        forwards.set(0.0F, 0.0F, 1.0F).rotate(rotation);
        up.set(0.0F, 1.0F, 0.0F).rotate(rotation);
        left.set(1.0F, 0.0F, 0.0F).rotate(rotation);
        wormholes$oriented = true;
    }

    @Override
    public boolean wormholes$oriented() {
        return wormholes$oriented;
    }
}
