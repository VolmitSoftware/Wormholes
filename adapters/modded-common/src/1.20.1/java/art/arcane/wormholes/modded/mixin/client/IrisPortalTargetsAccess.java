package art.arcane.wormholes.modded.mixin.client;

import net.irisshaders.iris.targets.RenderTargets;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = RenderTargets.class, remap = false)
public interface IrisPortalTargetsAccess {
    @Accessor("cachedDepthBufferVersion")
    void wormholes$depthBufferVersion(int version);
}
