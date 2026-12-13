package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.iris.IrisDestinationWorld;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/**
 * Iris's own uniforms of a pack view frame: thunder, sea level and the eye are the destination's; the camera's block
 * selection is not in the view, nor are its level's lightning bolts unless the view leads into that level.
 */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.uniforms.IrisExclusiveUniforms", remap = false)
public abstract class IrisDestinationExclusiveUniformsMixin {
    @Inject(method = "getThunderStrength", at = @At("HEAD"), cancellable = true)
    private static void wormholes$destinationThunder(CallbackInfoReturnable<Float> callback) {
        IrisDestinationWorld.Destination destination = IrisDestinationWorld.current();
        if (destination != null) {
            callback.setReturnValue(destination.thunder());
        }
    }

    @Inject(method = "getEyePosition", at = @At("HEAD"), cancellable = true)
    private static void wormholes$destinationEye(CallbackInfoReturnable<Vector3d> callback) {
        IrisDestinationWorld.Destination destination = IrisDestinationWorld.current();
        if (destination != null) {
            callback.setReturnValue(new Vector3d(destination.eye().x, destination.eye().y, destination.eye().z));
        }
    }

    @Inject(method = "getCurrentSelectedBlockId", at = @At("HEAD"), cancellable = true)
    private static void wormholes$noSelectedBlock(CallbackInfoReturnable<Integer> callback) {
        if (IrisDestinationWorld.current() != null) {
            callback.setReturnValue(0);
        }
    }

    @Inject(method = "getCurrentSelectedBlockPos", at = @At("HEAD"), cancellable = true)
    private static void wormholes$noSelectedBlockPosition(CallbackInfoReturnable<Vector3f> callback) {
        if (IrisDestinationWorld.current() != null) {
            callback.setReturnValue(new Vector3f(-256.0F));
        }
    }

    @WrapOperation(method = "*", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/ClientLevel;getSeaLevel()I"))
    private static int wormholes$destinationSeaLevel(ClientLevel level, Operation<Integer> original) {
        IrisDestinationWorld.Destination destination = IrisDestinationWorld.current();
        return destination != null ? destination.seaLevel() : original.call(level);
    }

    @WrapOperation(method = "*", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/multiplayer/ClientLevel;entitiesForRendering()Ljava/lang/Iterable;"))
    private static Iterable<Entity> wormholes$destinationBolts(ClientLevel level, Operation<Iterable<Entity>> original) {
        IrisDestinationWorld.Destination destination = IrisDestinationWorld.current();
        return destination == null || destination.sameLevel() ? original.call(level) : List.of();
    }
}
