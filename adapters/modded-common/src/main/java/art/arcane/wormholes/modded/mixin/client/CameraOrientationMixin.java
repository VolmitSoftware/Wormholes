package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.CameraOrientationAccess;
import net.minecraft.client.Camera;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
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
public abstract class CameraOrientationMixin implements CameraOrientationAccess {
    @Shadow private Entity entity;
    @Shadow private float eyeHeight;
    @Shadow private float eyeHeightOld;
    @Shadow private int matrixPropertiesDirty;
    @Shadow @Final private Quaternionf rotation;
    @Shadow @Final private Vector3f forwards;
    @Shadow @Final private Vector3f up;
    @Shadow @Final private Vector3f left;
    @Unique private Entity wormholes$scaleEntity;
    @Unique private float wormholes$entityScale = 1.0F;

    @Inject(method = "tick", at = @At("HEAD"))
    private void wormholes$beforeEyeHeightTick(CallbackInfo callback) {
        wormholes$scaleEyeHistory();
    }

    @Inject(method = "alignWithEntity", at = @At("HEAD"))
    private void wormholes$beforeAlignment(float partialTicks, CallbackInfo callback) {
        wormholes$scaleEyeHistory();
    }

    @Override
    public void wormholes$orientation(Quaternionf orientation) {
        rotation.set(orientation);
        forwards.set(0.0F, 0.0F, -1.0F).rotate(rotation);
        up.set(0.0F, 1.0F, 0.0F).rotate(rotation);
        left.set(-1.0F, 0.0F, 0.0F).rotate(rotation);
        matrixPropertiesDirty |= 3;
    }

    @Unique
    private void wormholes$scaleEyeHistory() {
        if (entity == null) {
            wormholes$scaleEntity = null;
            wormholes$entityScale = 1.0F;
            return;
        }
        float scale = entity instanceof LivingEntity living ? living.getScale() : 1.0F;
        if (entity != wormholes$scaleEntity) {
            wormholes$scaleEntity = entity;
            wormholes$entityScale = scale;
            eyeHeight = entity.getEyeHeight();
            eyeHeightOld = eyeHeight;
            return;
        }
        if (scale != wormholes$entityScale) {
            float ratio = scale / wormholes$entityScale;
            eyeHeight *= ratio;
            eyeHeightOld *= ratio;
            wormholes$entityScale = scale;
        }
    }
}
