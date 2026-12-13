package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.iris.IrisDestinationWorld;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.caffeinemc.mods.sodium.client.util.FogParameters;
import net.caffeinemc.mods.sodium.client.util.FogStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/** {@code fogStart}, {@code fogEnd} and {@code iris_Fog*} of a pack view frame: the destination's fog at the view's eye. */
@Pseudo
@Mixin(targets = {"net.irisshaders.iris.uniforms.FogUniforms", "net.irisshaders.iris.uniforms.IrisInternalUniforms"}, remap = false)
public abstract class IrisDestinationFogMixin {
    @WrapOperation(method = "*", at = @At(value = "INVOKE",
        target = "Lnet/caffeinemc/mods/sodium/client/util/FogStorage;sodium$getFogParameters()Lnet/caffeinemc/mods/sodium/client/util/FogParameters;"))
    private static FogParameters wormholes$destinationFog(FogStorage storage, Operation<FogParameters> original) {
        IrisDestinationWorld.Destination destination = IrisDestinationWorld.current();
        return destination != null ? destination.fog() : original.call(storage);
    }
}
