package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.iris.IrisDestinationWorld;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.EndFlashState;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/**
 * The End checks of a pack view frame's shadow light and End flash position: the destination's dimension and flashes decide.
 */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.uniforms.CelestialUniforms", remap = false)
public abstract class IrisDestinationCelestialMixin {
    @WrapOperation(method = "*", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/multiplayer/ClientLevel;dimension()Lnet/minecraft/resources/ResourceKey;"))
    private ResourceKey<Level> wormholes$destinationDimension(ClientLevel level, Operation<ResourceKey<Level>> original) {
        IrisDestinationWorld.Destination destination = IrisDestinationWorld.current();
        return destination != null ? destination.dimension() : original.call(level);
    }

    @WrapOperation(method = "*", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/multiplayer/ClientLevel;endFlashState()Lnet/minecraft/client/renderer/EndFlashState;"))
    private EndFlashState wormholes$destinationFlash(ClientLevel level, Operation<EndFlashState> original) {
        IrisDestinationWorld.Destination destination = IrisDestinationWorld.current();
        return destination == null || destination.sameLevel() ? original.call(level) : destination.endFlash();
    }
}
