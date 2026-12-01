package art.arcane.optics.gravity.mixin;

import art.arcane.optics.gravity.GravityHooks;
import art.arcane.optics.gravity.GravityTracked;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerPlayerConnection;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Set;

@Mixin(targets = "net.minecraft.server.level.ChunkMap$TrackedEntity")
public abstract class GravityEntityTrackingMixin implements GravityTracked {
    @Shadow @Final Entity entity;
    @Shadow @Final private Set<ServerPlayerConnection> seenBy;
    @Unique
    private boolean optics$alreadyTracking;

    @Override
    public Set<ServerPlayerConnection> opticsSeenBy() {
        return seenBy;
    }

    @Inject(method = "updatePlayer", at = @At("HEAD"))
    private void optics$beforeTracking(ServerPlayer player, CallbackInfo callback) {
        optics$alreadyTracking = seenBy.contains(player.connection);
    }

    @Inject(method = "updatePlayer", at = @At("TAIL"))
    private void optics$afterTracking(ServerPlayer player, CallbackInfo callback) {
        if (!optics$alreadyTracking && seenBy.contains(player.connection)) {
            GravityHooks.tracking(entity, player);
        }
    }
}
