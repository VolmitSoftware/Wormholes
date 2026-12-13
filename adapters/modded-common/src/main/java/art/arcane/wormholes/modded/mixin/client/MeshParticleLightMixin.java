package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.ClientMeshEntities;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** A view's particle reads its light from the view's snapshot, which holds the destination the client has no chunk for. */
@Mixin(Particle.class)
public abstract class MeshParticleLightMixin {
    @Redirect(method = "getLightCoords", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/multiplayer/ClientLevel;hasChunkAt(Lnet/minecraft/core/BlockPos;)Z"))
    private boolean wormholes$viewChunk(ClientLevel level, BlockPos position) {
        return ClientMeshEntities.inDestinationScope(level) || level.hasChunkAt(position);
    }
}
