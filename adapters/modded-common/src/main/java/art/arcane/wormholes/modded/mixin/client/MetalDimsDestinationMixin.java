package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.metal.MetalDestinationLevel;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Metal Shaders' dims module reads the Nether's biome and the overworld's biome and clock from the client level. While
 * Wormholes lights a portal view into another dimension with that module, those reads answer for the view's destination.
 */
@Pseudo
@Mixin(targets = "mcopt.metal.shade.dims.ShadeDims", remap = false)
public abstract class MetalDimsDestinationMixin {
    @WrapOperation(method = {"nether", "overworld"}, at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/multiplayer/ClientLevel;getBiome(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/core/Holder;"), require = 0)
    private static Holder<Biome> wormholes$destinationBiome(ClientLevel level, BlockPos position, Operation<Holder<Biome>> original) {
        Holder<Biome> destination = MetalDestinationLevel.biome();
        return destination != null ? destination : original.call(level, position);
    }

    @WrapOperation(method = "overworld", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/ClientLevel;getDefaultClockTime()J"), require = 0)
    private static long wormholes$destinationClock(ClientLevel level, Operation<Long> original) {
        return MetalDestinationLevel.biome() != null ? MetalDestinationLevel.clockTime() : original.call(level);
    }
}
