package art.arcane.wormholes.modded.mixin.client;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.gen.Accessor;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.shadows.ShadowRenderer", remap = false)
public interface IrisPortalShadowRendererAccess {
    @Mutable
    @Accessor("shouldRenderTerrain")
    void wormholes$renderTerrain(boolean render);

    @Mutable
    @Accessor("shouldRenderTranslucent")
    void wormholes$renderTranslucent(boolean render);

    @Mutable
    @Accessor("shouldRenderEntities")
    void wormholes$renderEntities(boolean render);

    @Mutable
    @Accessor("shouldRenderPlayer")
    void wormholes$renderPlayer(boolean render);

    @Mutable
    @Accessor("shouldRenderBlockEntities")
    void wormholes$renderBlockEntities(boolean render);

    @Mutable
    @Accessor("shouldRenderLightBlockEntities")
    void wormholes$renderLightBlockEntities(boolean render);

    @Mutable
    @Accessor("shouldRenderDH")
    void wormholes$renderDistantHorizons(boolean render);
}
