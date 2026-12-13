package art.arcane.wormholes.modded.mixin;

import art.arcane.wormholes.modded.clientview.PortalInteractionContext;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerPlayer.class)
public abstract class PortalActorLevelMixin implements PortalInteractionContext {
    @Unique private ServerLevel wormholes$interactionLevel;

    @Override
    public ServerLevel wormholes$interactionLevel(ServerLevel level) {
        ServerLevel previous = wormholes$interactionLevel;
        wormholes$interactionLevel = level;
        return previous;
    }

    @Inject(method = "level()Lnet/minecraft/server/level/ServerLevel;", at = @At("HEAD"), cancellable = true)
    private void wormholes$interactionWorld(CallbackInfoReturnable<ServerLevel> result) {
        if (wormholes$interactionLevel != null && wormholes$interactionLevel.getServer().isSameThread()) {
            result.setReturnValue(wormholes$interactionLevel);
        }
    }
}
