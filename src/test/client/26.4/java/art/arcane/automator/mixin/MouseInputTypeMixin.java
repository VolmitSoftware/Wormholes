package art.arcane.automator.mixin;

import art.arcane.automator.HiddenRenderer;
import net.minecraft.client.InputType;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MouseHandler.class)
public abstract class MouseInputTypeMixin {
    @Shadow
    private boolean cursorHidden;

    @Shadow
    public abstract void resetInputTypeAnchor();

    @Inject(method = "onInputTypeChanged(Lnet/minecraft/client/InputType;)V", at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private void keepCursorShown(InputType type, CallbackInfo callback) {
        if (HiddenRenderer.enabled()) {
            cursorHidden = false;
            if (type.isKeyboard()) {
                resetInputTypeAnchor();
            }
            callback.cancel();
        }
    }
}
