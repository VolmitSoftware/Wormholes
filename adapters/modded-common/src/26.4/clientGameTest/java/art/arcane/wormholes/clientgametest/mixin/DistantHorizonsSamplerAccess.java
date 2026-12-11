package art.arcane.wormholes.clientgametest.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(targets = "com.mojang.renderpearl.backend.opengl.GlSampler")
public interface DistantHorizonsSamplerAccess {
    @Accessor("id")
    int wormholesTest$id();
}
