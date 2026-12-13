package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.metal.MetalSlottedSection;
import art.arcane.wormholes.modded.client.render.metal.MetalTerrainStore;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(SectionRenderDispatcher.RenderSection.class)
public abstract class MetalSlotSectionMixin implements MetalSlottedSection {
    @Shadow
    @Final
    public int index;
    @Shadow
    private long uploadedTime;
    @Unique
    private int wormholes$slotBase;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void wormholes$slotBase(CallbackInfo ci) {
        wormholes$slotBase = MetalTerrainStore.constructingBase();
    }

    @Override
    public int wormholes$localIndex() {
        return index - wormholes$slotBase;
    }

    @Override
    public long wormholes$uploadedTime() {
        return uploadedTime;
    }
}
