package art.arcane.wormholes.clientgametest.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(targets = "com.mojang.renderpearl.backend.opengl.GlBuffer", remap = false)
public interface GlBufferHandleAccess {
    @Accessor("handle")
    int wormholesTest$handle();
}
