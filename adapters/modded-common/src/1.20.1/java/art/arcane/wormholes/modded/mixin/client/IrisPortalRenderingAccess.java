package art.arcane.wormholes.modded.mixin.client;

import com.google.common.collect.ImmutableList;
import net.irisshaders.iris.pipeline.CompositeRenderer;
import net.irisshaders.iris.pipeline.FinalPassRenderer;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.shadows.ShadowRenderTargets;
import net.irisshaders.iris.targets.ClearPass;
import net.irisshaders.iris.targets.RenderTargets;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = IrisRenderingPipeline.class, remap = false)
public interface IrisPortalRenderingAccess {
    @Accessor("prepareRenderer")
    CompositeRenderer wormholes$prepareRenderer();

    @Accessor("finalPassRenderer")
    FinalPassRenderer wormholes$finalPassRenderer();

    @Accessor("renderTargets")
    RenderTargets wormholes$renderTargets();

    @Accessor("shadowRenderTargets")
    ShadowRenderTargets wormholes$shadowRenderTargets();

    @Accessor("shadowClearPasses")
    void wormholes$shadowClearPasses(ImmutableList<ClearPass> passes);
}
