package art.arcane.optics.gravity.mixin.client;

import art.arcane.optics.gravity.client.GravityCameraState;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.GameRenderer;
import org.joml.Matrix3f;
import org.joml.Quaternionf;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(GameRenderer.class)
public abstract class GravityViewMixin {
    @Shadow @Final private Camera mainCamera;

    @WrapOperation(method = "renderLevel", at = @At(value = "INVOKE",
        target = "Lcom/mojang/blaze3d/systems/RenderSystem;setInverseViewRotationMatrix(Lorg/joml/Matrix3f;)V"))
    private void optics$gravityView(Matrix3f inverse, Operation<Void> original, @Local(argsOnly = true) PoseStack poseStack) {
        if (!(mainCamera instanceof GravityCameraState state) || !state.opticsOriented()) {
            original.call(inverse);
            return;
        }
        Quaternionf view = new Quaternionf(mainCamera.rotation()).rotateY((float) Math.PI).conjugate();
        PoseStack.Pose pose = poseStack.last();
        pose.pose().identity().rotate(view);
        pose.normal().identity().rotate(view);
        original.call(new Matrix3f(pose.normal()).invert());
    }
}
