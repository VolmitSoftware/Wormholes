package art.arcane.wormholes.modded.mixin;

import java.util.ArrayList;
import java.util.List;

import art.arcane.wormholes.modded.clientview.PortalInteractionContext;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ContainerUser;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.ContainerOpenersCounter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ContainerOpenersCounter.class)
public abstract class PortalOpenersMixin {
    // Vanilla's periodic nearby-entity query cannot see a player standing in a different dimension.
    @ModifyReturnValue(method = "getEntitiesWithContainerOpen", at = @At("RETURN"))
    private List<ContainerUser> wormholes$remoteOpeners(List<ContainerUser> local, Level level, BlockPos pos) {
        if (!(level instanceof ServerLevel world)) {
            return local;
        }
        List<ContainerUser> result = local;
        for (var player : world.getServer().getPlayerList().getPlayers()) {
            if (player.containerMenu != player.inventoryMenu && !player.isSpectator()
                && PortalInteractionContext.menuInRange(player, world, pos)
                && ((ContainerOpenersCounter) (Object) this).isOwnContainer(player) && !local.contains(player)) {
                if (result == local) {
                    result = new ArrayList<>(local);
                }
                result.add(player);
            }
        }
        return result;
    }
}
