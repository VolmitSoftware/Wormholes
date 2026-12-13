package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.ClientMeshEntities;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.biome.Biome;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Inside a view's scope precipitation is the destination's, from its biomes and surface. */
@Mixin(ClientLevel.class)
public abstract class MeshWeatherMixin {
    @Inject(method = "getPrecipitationAt", at = @At("HEAD"), cancellable = true)
    private void wormholesMeshPrecipitation(BlockPos position, CallbackInfoReturnable<Biome.Precipitation> callback) {
        ClientMeshEntities scene = ClientMeshEntities.inScope(this);
        if (scene != null) {
            callback.setReturnValue(scene.precipitation(position));
        }
    }
}
