package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.metal.MetalSlottedSection;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Vanilla's occlusion graph sizes its node array by the view area, so it keeps reading the index inside the view area. */
@Mixin(targets = "net.minecraft.client.renderer.SectionOcclusionGraph$SectionToNodeMap")
public abstract class MetalSlotNodeMapMixin {
    @Redirect(method = {"put", "get"}, at = @At(value = "FIELD",
        target = "Lnet/minecraft/client/renderer/chunk/SectionRenderDispatcher$RenderSection;index:I", opcode = Opcodes.GETFIELD))
    private int wormholes$localIndex(SectionRenderDispatcher.RenderSection section) {
        return ((MetalSlottedSection) section).wormholes$localIndex();
    }
}
