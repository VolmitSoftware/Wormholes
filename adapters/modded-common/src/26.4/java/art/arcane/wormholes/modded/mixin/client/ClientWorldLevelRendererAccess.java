package art.arcane.wormholes.modded.mixin.client;

import com.mojang.renderpearl.api.textures.GpuSampler;
import net.minecraft.client.renderer.CloudRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.SkyRenderer;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(LevelRenderer.class)
public interface ClientWorldLevelRendererAccess {
    @Mutable
    @Accessor("levelRenderState")
    void wormholes$levelRenderState(LevelRenderState state);

    @Mutable
    @Accessor("cloudRenderer")
    void wormholes$cloudRenderer(CloudRenderer renderer);

    @Accessor("skyRenderer")
    void wormholes$skyRenderer(SkyRenderer renderer);

    @Accessor("chunkLayerSampler")
    GpuSampler wormholes$chunkLayerSampler();

    @Accessor("chunkLayerSampler")
    void wormholes$chunkLayerSampler(GpuSampler sampler);
}
