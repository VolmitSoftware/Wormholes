package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.WormholesRenderers;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import org.lwjgl.system.Platform;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Iris releases terrain texel views on the render fence. Keep their backing section
 * times alive until those views are gone. On Apple GL, freeing the buffer earlier
 * can crash the driver on the next allocation during a shader or terrain reload.
 */
@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.UniformBufferManager", remap = false)
public abstract class SodiumSectionTimeMixin {
    @WrapOperation(method = {"delete", "resizeIfNeeded"}, at = @At(value = "INVOKE",
        target = "Lcom/mojang/renderpearl/api/buffers/GpuBuffer;close()V"))
    private void wormholes$retireSectionTimes(GpuBuffer buffer, Operation<Void> original) {
        if (Platform.get() == Platform.MACOSX && WormholesRenderers.openGl()) {
            RenderSystem.queueFencedTask(() -> original.call(buffer));
        } else {
            original.call(buffer);
        }
    }
}
