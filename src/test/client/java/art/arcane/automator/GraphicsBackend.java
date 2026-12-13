package art.arcane.automator;

import com.mojang.blaze3d.systems.RenderSystem;

final class GraphicsBackend {
    private GraphicsBackend() {
    }

    // OpenGL state exists only on the OpenGL backend.
    static boolean openGl() {
        return "OpenGL".equals(RenderSystem.getDevice().getDeviceInfo().backendName());
    }
}
