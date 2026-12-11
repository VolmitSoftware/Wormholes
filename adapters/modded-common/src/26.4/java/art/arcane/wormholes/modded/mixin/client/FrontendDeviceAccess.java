package art.arcane.wormholes.modded.mixin.client;

import com.mojang.renderpearl.backend.api.GpuDeviceBackend;
import com.mojang.renderpearl.frontend.FrontendGpuDevice;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(FrontendGpuDevice.class)
public interface FrontendDeviceAccess {
    @Accessor("backend")
    GpuDeviceBackend wormholes$backend();
}
