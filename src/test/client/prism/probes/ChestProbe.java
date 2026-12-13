package prism.probes;

import net.minecraft.client.renderer.blockentity.ChestRenderer;
import net.minecraft.client.renderer.blockentity.state.ChestRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ChestRenderer.class)
abstract class ChestProbe {
    private int lastLid = -1;

    @Inject(method = "extractRenderState(Lnet/minecraft/world/level/block/entity/BlockEntity;Lnet/minecraft/client/renderer/blockentity/state/ChestRenderState;FLnet/minecraft/world/phys/Vec3;Lnet/minecraft/client/renderer/feature/ModelFeatureRenderer$CrumblingOverlay;)V", at = @At("RETURN"))
    private void lid(BlockEntity chest, ChestRenderState state, float tick, Vec3 eye, ModelFeatureRenderer.CrumblingOverlay overlay, CallbackInfo ci) {
        boolean streamed = art.arcane.wormholes.modded.client.ClientMeshEntities.active() != null;
        if (streamed != Boolean.getBoolean("wormholes.prism.metal")) return;
        if (chest.getBlockPos().getX() == 1125 && Math.round(state.open * 4) != lastLid) {
            lastLid = Math.round(state.open * 4);
            System.out.println("PRISMCHECK lid " + lastLid);
        }
    }
}
