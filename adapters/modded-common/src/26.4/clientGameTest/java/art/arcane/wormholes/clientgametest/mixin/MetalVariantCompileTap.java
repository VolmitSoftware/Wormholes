package art.arcane.wormholes.clientgametest.mixin;

import art.arcane.wormholes.clientgametest.MetalBenchTap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Counts the pipeline variants Metal Shaders compiles and how many of them end with a pipeline state. */
@Pseudo
@Mixin(targets = "mcopt.metal.MetalPipeline", remap = false)
public abstract class MetalVariantCompileTap {
    @Inject(method = "variant", at = @At(value = "INVOKE", target = "Lmcopt/metal/MetalPipeline;libraryNew(JLorg/lwjgl/system/MemoryStack;Ljava/lang/String;J)J", ordinal = 0))
    private void wormholesBench$compile(int[] formats, boolean depth, boolean pulled, CallbackInfoReturnable<Long> callback) {
        MetalBenchTap.compileStarted();
    }

    @Inject(method = "variant", at = @At(value = "INVOKE", target = "Lmcopt/metal/MetalPipeline;variantBuilt(Ljava/lang/String;J)V"))
    private void wormholesBench$built(int[] formats, boolean depth, boolean pulled, CallbackInfoReturnable<Long> callback) {
        MetalBenchTap.compileBuilt();
    }
}
