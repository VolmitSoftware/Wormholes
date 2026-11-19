package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.iris.IrisShadedViews;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * The pack's biome uniforms read the biome at the player's block in the player's level. A shaded view reads the
 * destination's biome instead, which tints its fog and sky the way standing there does (the Nether's per-biome fog).
 */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.uniforms.BiomeUniforms", remap = false)
public abstract class IrisPortalBiomeMixin {
    @Redirect(method = "*", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/level/Level;getBiome(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/core/Holder;", remap = true))
    private static Holder<Biome> wormholes$viewBiome(Level level, BlockPos position) {
        Holder<Biome> destination = IrisShadedViews.biome();
        return destination != null ? destination : level.getBiome(position);
    }
}
