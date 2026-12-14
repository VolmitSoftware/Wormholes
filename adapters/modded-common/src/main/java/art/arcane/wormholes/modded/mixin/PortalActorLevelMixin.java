package art.arcane.wormholes.modded.mixin;

import art.arcane.wormholes.modded.clientview.PortalInteractionContext;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ServerPlayer.class)
public abstract class PortalActorLevelMixin {
    @ModifyReturnValue(method = "level()Lnet/minecraft/server/level/ServerLevel;", at = @At("RETURN"))
    private ServerLevel wormholes$interactionWorld(ServerLevel actual) {
        var context = PortalInteractionContext.current(this);
        return context == null ? actual : context.view().world();
    }
}
