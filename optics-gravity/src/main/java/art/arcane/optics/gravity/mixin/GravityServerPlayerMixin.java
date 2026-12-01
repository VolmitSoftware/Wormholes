package art.arcane.optics.gravity.mixin;

import art.arcane.optics.crossing.GravityEase;
import art.arcane.optics.gravity.GravityHooks;
import art.arcane.optics.gravity.GravitySelf;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerPlayer.class)
public abstract class GravityServerPlayerMixin implements GravitySelf {
    @Unique
    private GravityEase optics$sentGravity = GravityHooks.SETTLED;

    @Override
    public GravityEase opticsSentGravity() {
        return optics$sentGravity;
    }

    @Override
    public void opticsSentGravity(GravityEase ease) {
        optics$sentGravity = ease;
    }

    @Inject(method = "restoreFrom", at = @At("TAIL"))
    private void optics$respawnGravity(ServerPlayer previous, boolean alive, CallbackInfo callback) {
        GravityHooks.respawn((ServerPlayer) (Object) this, previous, alive);
    }

    @Inject(method = "tick", at = @At("HEAD"))
    private void optics$syncOwnGravity(CallbackInfo callback) {
        GravityHooks.tick((ServerPlayer) (Object) this);
    }
}
