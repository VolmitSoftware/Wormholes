package art.arcane.optics.gravity.mixin.client;

import art.arcane.optics.gravity.client.GravityClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
public abstract class GravityClientTickMixin {
    @Shadow public ClientLevel level;

    @Inject(method = "tick", at = @At("HEAD"))
    private void optics$gravityTick(CallbackInfo callback) {
        GravityClient.tick(level);
    }
}
