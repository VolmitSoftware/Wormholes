package art.arcane.wormholes.modded.mixin.client;

import com.mojang.renderpearl.backend.opengl.GlStateManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(targets = "com.mojang.renderpearl.backend.opengl.GlDevice")
public interface GlDeviceAccess {
    @Accessor("stateManager")
    GlStateManager wormholes$stateManager();
}
