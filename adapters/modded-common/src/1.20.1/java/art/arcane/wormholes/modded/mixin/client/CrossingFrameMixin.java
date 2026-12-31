package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.CameraOrientation;
import art.arcane.wormholes.modded.client.WormholesClient;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
public abstract class CrossingFrameMixin {
    @Shadow @Final private Camera mainCamera;
    @Unique private Matrix4f wormholes$cullProjection;

    @Inject(method = "renderLevel", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/Camera;setup(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/world/entity/Entity;ZZF)V",
        shift = At.Shift.AFTER))
    private void wormholes$moveCamera(float partialTick, long nanos, PoseStack pose, CallbackInfo callback) {
        WormholesClient client = WormholesClient.instance();
        if (client != null) {
            client.seamlessTravel().frame(mainCamera, partialTick);
        }
    }

    // Vanilla has turned the pose by yaw and pitch alone, which say nothing about a rolled camera.
    @WrapOperation(method = "renderLevel", at = @At(value = "INVOKE",
        target = "Lcom/mojang/blaze3d/systems/RenderSystem;setInverseViewRotationMatrix(Lorg/joml/Matrix3f;)V"))
    private void wormholes$turnView(Matrix3f inverse, Operation<Void> original, @Local(argsOnly = true) PoseStack pose) {
        if (!CameraOrientation.oriented(mainCamera)) {
            original.call(inverse);
            return;
        }
        pose.setIdentity();
        pose.mulPose(CameraOrientation.view(mainCamera));
        original.call(new Matrix3f(pose.last().normal()).invert());
    }

    @WrapOperation(method = "renderLevel", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/LevelRenderer;prepareCullFrustum(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/world/phys/Vec3;Lorg/joml/Matrix4f;)V"))
    private void wormholes$rememberCulling(LevelRenderer renderer, PoseStack pose, Vec3 position, Matrix4f projection, Operation<Void> original) {
        wormholes$cullProjection = projection;
        original.call(renderer, pose, position, projection);
    }

    @WrapOperation(method = "renderLevel", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/LevelRenderer;renderLevel(Lcom/mojang/blaze3d/vertex/PoseStack;FJZLnet/minecraft/client/Camera;Lnet/minecraft/client/renderer/GameRenderer;Lnet/minecraft/client/renderer/LightTexture;Lorg/joml/Matrix4f;)V"))
    private void wormholes$drawCrossing(LevelRenderer renderer, PoseStack pose, float partialTick, long nanos, boolean outline, Camera camera,
                                        GameRenderer game, LightTexture light, Matrix4f projection, Operation<Void> original) {
        WormholesClient client = WormholesClient.instance();
        if (client == null) {
            original.call(renderer, pose, partialTick, nanos, outline, camera, game, light, projection);
            return;
        }
        client.seamlessTravel().view().within(() -> {
            LevelRenderer installed = Minecraft.getInstance().levelRenderer;
            if (installed != renderer) {
                installed.prepareCullFrustum(pose, camera.getPosition(), wormholes$cullProjection);
            }
            original.call(installed, pose, partialTick, nanos, outline, camera, game, game.lightTexture(), projection);
        });
    }

    @Inject(method = "renderLevel", at = @At("RETURN"))
    private void wormholes$returnCamera(float partialTick, long nanos, PoseStack pose, CallbackInfo callback) {
        WormholesClient client = WormholesClient.instance();
        if (client != null) {
            client.seamlessTravel().view().finish(mainCamera);
        }
    }
}
