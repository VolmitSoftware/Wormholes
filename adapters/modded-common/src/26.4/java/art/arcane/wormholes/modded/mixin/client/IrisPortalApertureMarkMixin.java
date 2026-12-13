package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.iris.IrisApertureClip;
import art.arcane.wormholes.modded.client.render.iris.IrisApertureMarked;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.pipeline.IrisRenderingPipeline", remap = false)
public abstract class IrisPortalApertureMarkMixin implements IrisApertureMarked {
    @Unique
    private final boolean wormholes$apertureClipped = IrisApertureClip.constructingClipped();

    @Override
    public boolean wormholes$apertureClipped() {
        return wormholes$apertureClipped;
    }
}
