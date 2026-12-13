package prism.probes;

import prism.PortalWalk;

import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
abstract class FrameProbe {
    @Inject(method = "runTick", at = @At("RETURN"))
    private void measured(CallbackInfo ci) {
        PortalWalk.frame();
    }
}
