package art.arcane.wormholes.clientgametest.mixin;

import art.arcane.wormholes.clientgametest.ParticleEmissions;
import art.arcane.wormholes.modded.client.ClientMeshEntities;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Every animate sample the level takes, split by whether a view's destination scope was active, for {@link ParticleEmissions}. */
@Mixin(ClientLevel.class)
public abstract class AnimateSampleTap {
    @Inject(method = "doAnimateTick", at = @At("HEAD"))
    private void wormholesTest$sample(int x, int y, int z, int range, RandomSource random, Block marker, BlockPos.MutableBlockPos position,
                                      CallbackInfo callback) {
        if (ParticleEmissions.recording) {
            ParticleEmissions.sampled(ClientMeshEntities.inScope(this) != null);
        }
    }
}
