package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.metal.MetalTerrainStore;
import net.minecraft.client.RotatingSectionStorage;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ViewArea.class)
public abstract class MetalSlotViewAreaMixin implements MetalTerrainStore.Sections {
    @Shadow
    @Final
    private RotatingSectionStorage<SectionRenderDispatcher.RenderSection> sections;

    @Override
    public Iterable<SectionRenderDispatcher.RenderSection> wormholes$sections() {
        return sections;
    }

    @ModifyVariable(method = "lambda$new$0", at = @At("HEAD"), argsOnly = true)
    private static int wormholes$slot(int index) {
        return index + MetalTerrainStore.constructingBase();
    }

    @Inject(method = "releaseAllBuffers", at = @At("TAIL"))
    private void wormholes$releaseSlots(CallbackInfo ci) {
        MetalTerrainStore.released((ViewArea) (Object) this);
    }
}
