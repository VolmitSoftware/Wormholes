package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.metal.MetalTerrainStore;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.SectionOcclusionGraph;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelRenderer.class)
public abstract class MetalSlotLevelRendererMixin {
    @WrapOperation(method = "invalidateCompiledGeometry", at = @At(value = "NEW", target = "net/minecraft/client/renderer/ViewArea"))
    private ViewArea wormholes$slotRange(SectionRenderDispatcher dispatcher, int minY, int maxY, int minSectionY, int maxSectionY, int renderDistance,
                                         SectionOcclusionGraph graph, Operation<ViewArea> original) {
        LevelRenderer renderer = (LevelRenderer) (Object) this;
        MetalTerrainStore.beginViewArea(renderer, renderDistance, minSectionY, maxSectionY);
        ViewArea area;
        try {
            area = original.call(dispatcher, minY, maxY, minSectionY, maxSectionY, renderDistance, graph);
        } catch (RuntimeException failure) {
            MetalTerrainStore.abandonViewArea(renderer);
            throw failure;
        }
        MetalTerrainStore.endViewArea(renderer, area);
        return area;
    }

    @Inject(method = "render", at = @At("HEAD"))
    private void wormholes$drawnTerrain(CallbackInfo ci) {
        MetalTerrainStore.drawing((LevelRenderer) (Object) this);
    }

    @WrapMethod(method = "resetLevelRenderData")
    private void wormholes$tearDown(Operation<Void> original) {
        LevelRenderer previous = MetalTerrainStore.tearingDown((LevelRenderer) (Object) this);
        try {
            original.call();
        } finally {
            MetalTerrainStore.tornDown(previous);
        }
    }
}
