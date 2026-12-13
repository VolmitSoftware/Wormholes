package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.metal.MetalTerrainStore;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.extract.LevelExtractor;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(LevelExtractor.class)
public abstract class MetalSlotExtractorMixin {
    @Shadow
    @Final
    private LevelRenderer levelRenderer;

    @WrapMethod(method = "setLevel")
    private void wormholes$tearDown(ClientLevel level, Operation<Void> original) {
        if (level != null) {
            original.call(level);
            return;
        }
        LevelRenderer previous = MetalTerrainStore.tearingDown(levelRenderer);
        try {
            original.call(level);
        } finally {
            MetalTerrainStore.tornDown(previous);
        }
    }
}
