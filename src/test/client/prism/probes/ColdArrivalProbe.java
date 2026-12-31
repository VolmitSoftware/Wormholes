package prism.probes;

import art.arcane.wormholes.modded.client.world.LevelScenes;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = LevelScenes.class, remap = false)
abstract class ColdArrivalProbe {
    @Unique private static int prismCrossings;

    @Inject(method = "enter", at = @At("RETURN"))
    private static void dropPreparedTerrain(ClientLevel level, Vec3 eye, CallbackInfo ci) {
        if (++prismCrossings == 5) {
            LevelScenes.scene(level).extractor().allChanged();
            System.out.println("PRISMCHECK forced cold arrival");
        }
    }
}
