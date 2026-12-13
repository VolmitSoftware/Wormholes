package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.ClientMeshEntities;
import net.minecraft.client.renderer.WeatherEffectRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Inside a view's scope precipitation is the destination's, from its biomes and surface. */
@Mixin(WeatherEffectRenderer.class)
public abstract class MeshWeatherMixin {
    @Inject(method = "getPrecipitationAt", at = @At("HEAD"), cancellable = true)
    private void wormholesMeshPrecipitation(Level level, BlockPos position, CallbackInfoReturnable<Biome.Precipitation> callback) {
        ClientMeshEntities scene = ClientMeshEntities.inScope(level);
        if (scene != null) {
            callback.setReturnValue(scene.precipitation(position));
        }
    }
}
