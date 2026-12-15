package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.PortalGrabInput;
import net.minecraft.client.KeyboardHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyboardHandler.class)
public abstract class PortalGrabKeyboardMixin {
    @Inject(method = "keyPress", at = @At("HEAD"))
    private void wormholes$shift(long window, int key, int scanCode, int action, int modifiers, CallbackInfo callback) {
        PortalGrabInput.shift(key, action);
    }
}
