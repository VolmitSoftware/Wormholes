package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.stencil.VanillaViewTerrain;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.SectionOcclusionGraph;
import net.minecraft.client.renderer.extract.LevelExtractor;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelExtractor.class)
public abstract class VanillaTerrainExtractorMixin {
    @Shadow @Final private LevelRenderer levelRenderer;

    @Inject(method = "extract", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/LevelRenderer;visibleSections()Lit/unimi/dsi/fastutil/objects/ObjectArrayList;"))
    private void wormholes$discoverInitializedTerrain(DeltaTracker tracker, Camera camera, float partialTicks, CallbackInfo callback) {
        VanillaViewTerrain.INSTANCE.discoverSections(levelRenderer, camera);
    }

    // The graph reports new sections once. A view that borrows the main renderer must leave that report to the main view.
    @WrapOperation(method = "extract", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/SectionOcclusionGraph;consumeFrustumUpdate()Z"))
    private boolean wormholes$leaveFrustumUpdate(SectionOcclusionGraph graph, Operation<Boolean> original) {
        return !VanillaViewTerrain.INSTANCE.inLayer(levelRenderer) && original.call(graph);
    }
}
