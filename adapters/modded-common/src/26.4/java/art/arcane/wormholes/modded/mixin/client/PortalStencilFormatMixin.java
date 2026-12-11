package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.stencil.PortalStencil;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.mojang.renderpearl.api.GpuFormat;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(targets = {
    "net.minecraft.client.renderer.RenderPassLayouts",
    "com.mojang.blaze3d.resource.RenderTargetDescriptor$TextureProperties",
    "net.minecraft.client.renderer.LevelRenderer",
    "net.minecraft.client.renderer.GameRenderer",
    "net.minecraft.client.gui.render.GuiItemAtlas"
})
public abstract class PortalStencilFormatMixin {
    @ModifyExpressionValue(method = {"<clinit>", "<init>", "render"}, at = @At(value = "FIELD",
        target = "Lcom/mojang/renderpearl/api/GpuFormat;D32_FLOAT:Lcom/mojang/renderpearl/api/GpuFormat;"))
    private static GpuFormat wormholes$stencilDepth(GpuFormat depth) {
        return PortalStencil.mainDepthFormat(depth);
    }
}
