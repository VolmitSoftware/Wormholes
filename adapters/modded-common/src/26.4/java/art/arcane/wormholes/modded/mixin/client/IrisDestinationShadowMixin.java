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
 * The shadow camera of a pack view frame: in the End it looks along the destination's End flash, the light the pack shades
 * with there, so the shadow map agrees with {@code shadowLightPosition}.
 */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.shadows.ShadowMatrices", remap = false)
public abstract class IrisDestinationShadowMixin {
    @WrapOperation(method = "createBaselineModelViewMatrix", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/multiplayer/ClientLevel;dimension()Lnet/minecraft/resources/ResourceKey;"))
    private static ResourceKey<Level> wormholes$destinationDimension(ClientLevel level, Operation<ResourceKey<Level>> original) {
        IrisDestinationWorld.Destination destination = IrisDestinationWorld.current();
        return destination == null ? original.call(level) : destination.dimension();
    }

    @WrapOperation(method = "createBaselineModelViewMatrix", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/multiplayer/ClientLevel;endFlashState()Lnet/minecraft/client/renderer/EndFlashState;"))
    private static EndFlashState wormholes$destinationFlash(ClientLevel level, Operation<EndFlashState> original) {
        IrisDestinationWorld.Destination destination = IrisDestinationWorld.current();
        return destination == null || destination.sameLevel() ? original.call(level) : destination.endFlash();
    }
}
