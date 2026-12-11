package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.iris.IrisClipPrograms;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

import java.util.List;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.compat.dh.IrisDhProgram", remap = false)
public abstract class IrisPortalDistantProgramMixin {
    @WrapMethod(method = "drawBatch")
    private void wormholes$distantClip(List<?> draws, Operation<Void> original) {
        try (IrisClipPrograms.DistantScope scope = IrisClipPrograms.distant()) {
            original.call(draws);
        }
    }
}
