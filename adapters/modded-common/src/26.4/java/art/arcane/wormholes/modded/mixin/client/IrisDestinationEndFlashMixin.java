package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.iris.IrisDestinationWorld;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.EndFlashState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/** {@code endFlashIntensity} of a pack view frame: the destination's End flashes. */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.uniforms.EndFlashStorage", remap = false)
public abstract class IrisDestinationEndFlashMixin {
    @WrapOperation(method = "tick", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/multiplayer/ClientLevel;endFlashState()Lnet/minecraft/client/renderer/EndFlashState;"))
    private EndFlashState wormholes$destinationFlash(ClientLevel level, Operation<EndFlashState> original) {
        IrisDestinationWorld.Destination destination = IrisDestinationWorld.current();
        return destination == null || destination.sameLevel() ? original.call(level) : destination.endFlash();
    }
}
