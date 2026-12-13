package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.iris.IrisDestinationWorld;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.level.dimension.DimensionType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/**
 * The dimension uniforms of a pack view frame. Iris reads them from the level its pipeline was created in, which for a
 * destination dimension's pipeline is whatever level the camera was in at the time.
 */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.uniforms.IrisExclusiveUniforms$WorldInfoUniforms", remap = false)
public abstract class IrisDestinationDimensionMixin {
    @WrapOperation(method = "*", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/dimension/DimensionType;minY()I"))
    private static int wormholes$destinationMinY(DimensionType type, Operation<Integer> original) {
        IrisDestinationWorld.Destination destination = IrisDestinationWorld.current();
        return destination != null ? destination.environment().dimension().minY() : original.call(type);
    }

    @WrapOperation(method = "*", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/dimension/DimensionType;height()I"))
    private static int wormholes$destinationHeight(DimensionType type, Operation<Integer> original) {
        IrisDestinationWorld.Destination destination = IrisDestinationWorld.current();
        return destination != null ? destination.environment().dimension().height() : original.call(type);
    }

    @WrapOperation(method = "*", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/dimension/DimensionType;logicalHeight()I"))
    private static int wormholes$destinationLogicalHeight(DimensionType type, Operation<Integer> original) {
        IrisDestinationWorld.Destination destination = IrisDestinationWorld.current();
        return destination != null ? destination.environment().world().logicalHeight() : original.call(type);
    }

    @WrapOperation(method = "*", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/dimension/DimensionType;hasCeiling()Z"))
    private static boolean wormholes$destinationCeiling(DimensionType type, Operation<Boolean> original) {
        IrisDestinationWorld.Destination destination = IrisDestinationWorld.current();
        return destination != null ? destination.environment().world().hasCeiling() : original.call(type);
    }

    @WrapOperation(method = "*", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/dimension/DimensionType;hasSkyLight()Z"))
    private static boolean wormholes$destinationSkyLight(DimensionType type, Operation<Boolean> original) {
        IrisDestinationWorld.Destination destination = IrisDestinationWorld.current();
        return destination != null ? destination.environment().dimension().hasSkyLight() : original.call(type);
    }

    @WrapOperation(method = "*", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/dimension/DimensionType;ambientLight()F"))
    private static float wormholes$destinationAmbientLight(DimensionType type, Operation<Float> original) {
        IrisDestinationWorld.Destination destination = IrisDestinationWorld.current();
        return destination != null ? destination.environment().world().ambientLight() : original.call(type);
    }
}
