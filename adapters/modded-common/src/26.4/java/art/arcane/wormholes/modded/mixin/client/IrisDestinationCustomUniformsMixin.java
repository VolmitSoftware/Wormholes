package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.iris.IrisDestinationWorld;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The hardcoded custom uniforms of a pack view frame: time angle, eye sky light, cave eye, precipitation and the stored biome. */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.uniforms.HardcodedCustomUniforms", remap = false)
public abstract class IrisDestinationCustomUniformsMixin {
    @Inject(method = "getWorldDayTime", at = @At("HEAD"), cancellable = true)
    private static void wormholes$destinationTime(CallbackInfoReturnable<Integer> callback) {
        IrisDestinationWorld.Destination destination = IrisDestinationWorld.current();
        if (destination != null) {
            callback.setReturnValue(destination.dayTime());
        }
    }

    @Inject(method = "getEyeSkyBrightness", at = @At("HEAD"), cancellable = true)
    private static void wormholes$destinationEyeSkyLight(CallbackInfoReturnable<Float> callback) {
        IrisDestinationWorld.Destination destination = IrisDestinationWorld.current();
        if (destination != null) {
            callback.setReturnValue(destination.eyeSkyBrightness());
        }
    }

    @Inject(method = "getEyeInCave", at = @At("HEAD"), cancellable = true)
    private static void wormholes$destinationCave(CallbackInfoReturnable<Float> callback) {
        IrisDestinationWorld.Destination destination = IrisDestinationWorld.current();
        if (destination != null) {
            callback.setReturnValue(destination.eyeInCave());
        }
    }

    @Inject(method = "getRawPrecipitation", at = @At("HEAD"), cancellable = true)
    private static void wormholes$destinationPrecipitation(CallbackInfoReturnable<Float> callback) {
        IrisDestinationWorld.Destination destination = IrisDestinationWorld.current();
        if (destination != null) {
            callback.setReturnValue(switch (destination.precipitation()) {
                case RAIN -> 1.0F;
                case SNOW -> 2.0F;
                case NONE -> 0.0F;
            });
        }
    }

    @WrapOperation(method = "*", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/multiplayer/ClientLevel;getBiome(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/core/Holder;"))
    private static Holder<Biome> wormholes$destinationBiome(ClientLevel level, BlockPos position, Operation<Holder<Biome>> original) {
        IrisDestinationWorld.Destination destination = IrisDestinationWorld.current();
        return destination != null ? destination.biome() : original.call(level, position);
    }
}
