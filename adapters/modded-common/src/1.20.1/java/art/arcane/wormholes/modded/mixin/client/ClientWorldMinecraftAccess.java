package art.arcane.wormholes.modded.mixin.client;

import com.mojang.blaze3d.pipeline.RenderTarget;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(Minecraft.class)
public interface ClientWorldMinecraftAccess {
    @Mutable
    @Accessor("levelRenderer")
    void wormholes$levelRenderer(LevelRenderer renderer);

    @Mutable
    @Accessor("mainRenderTarget")
    void wormholes$mainRenderTarget(RenderTarget target);
}
