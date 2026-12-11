package art.arcane.wormholes.modded.client.render;

import art.arcane.wormholes.modded.mixin.client.FrontendDeviceAccess;
import art.arcane.wormholes.modded.mixin.client.GlDeviceAccess;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.backend.api.GpuDeviceBackend;
import com.mojang.renderpearl.backend.opengl.GlStateManager;

public final class PortalGlState {
    private PortalGlState() {
    }

    public static GlStateManager manager() {
        GpuDevice device = RenderSystem.getDevice();
        if (device instanceof FrontendDeviceAccess frontend) {
            GpuDeviceBackend backend = frontend.wormholes$backend();
            if (backend instanceof GlDeviceAccess gl) {
                return gl.wormholes$stateManager();
            }
        }
        throw new IllegalStateException("OpenGL state requested on a non-OpenGL render device");
    }
}
