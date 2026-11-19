package art.arcane.wormholes.modded.mixin.client;

import net.irisshaders.iris.pipeline.FinalPassRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = FinalPassRenderer.class, remap = false)
public interface IrisPortalFinalPassAccess {
    @Accessor("lastColorTextureVersion")
    void wormholes$colorTextureVersion(int version);
}
