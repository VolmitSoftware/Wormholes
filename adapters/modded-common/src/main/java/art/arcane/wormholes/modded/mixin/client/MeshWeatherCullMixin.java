package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.ClientMeshEntities;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.WeatherEffectRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.biome.Biome;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * A view's weather columns are in destination coordinates, so a wrapper that culls columns against the main camera's
 * frustum (MoreCulling's rain culling) would drop them; inside a view's scope the outermost wrapper answers from the
 * destination directly. The view's columns are already bounded by the weather radius around its mapped eye.
 */
@Mixin(value = WeatherEffectRenderer.class, priority = 1100)
public abstract class MeshWeatherCullMixin {
    @WrapOperation(method = "extractRenderState", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/multiplayer/ClientLevel;getPrecipitationAt(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/biome/Biome$Precipitation;"))
    private Biome.Precipitation wormholesViewPrecipitation(ClientLevel level, BlockPos position, Operation<Biome.Precipitation> original) {
        ClientMeshEntities scene = ClientMeshEntities.inScope(level);
        return scene != null ? scene.precipitation(position) : original.call(level, position);
    }
}
