package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.PortalGrabInput;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.input.KeyEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyboardHandler.class)
public abstract class PortalGrabKeyboardMixin {
    @Inject(method = "keyPress", at = @At("HEAD"))
    private void wormholes$shift(long window, int action, KeyEvent event, CallbackInfo callback) {
        PortalGrabInput.shift(event.key(), action);
    }
}
