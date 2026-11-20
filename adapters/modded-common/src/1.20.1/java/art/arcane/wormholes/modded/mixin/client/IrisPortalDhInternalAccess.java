package art.arcane.wormholes.modded.mixin.client;

import net.irisshaders.iris.compat.dh.DHCompatInternal;
import net.irisshaders.iris.gl.framebuffer.GlFramebuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = DHCompatInternal.class, remap = false)
public interface IrisPortalDhInternalAccess {
    @Accessor("storedDepthTex")
    int wormholes$storedDepthTex();

    @Accessor("dhTerrainFramebuffer")
    GlFramebuffer wormholes$terrainFramebuffer();

    @Accessor("dhWaterFramebuffer")
    GlFramebuffer wormholes$waterFramebuffer();

    @Accessor("dhGenericFramebuffer")
    GlFramebuffer wormholes$genericFramebuffer();
}
