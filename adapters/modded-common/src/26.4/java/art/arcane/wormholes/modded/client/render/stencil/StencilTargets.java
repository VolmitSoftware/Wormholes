package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.wormholes.modded.client.render.WormholesRenderers;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.renderpearl.api.GpuFormat;

/** Gives the main target, and everything that shares its pipelines, stencil bits. */
public final class StencilTargets {
    private StencilTargets() {
    }

    public static GpuFormat depthFormat(GpuFormat requested) {
        return requested == GpuFormat.D32_FLOAT && Device.STENCIL ? GpuFormat.D32_FLOAT_S8_UINT : requested;
    }

    public static boolean available(RenderTarget target) {
        return target.getDepthTexture() != null && target.getDepthTexture().getFormat().hasStencilAspect();
    }

    /** Pass layouts are built once, so the first answer has to stay the only one. */
    private static final class Device {
        private static final boolean STENCIL = WormholesRenderers.device().stencilAttachment();
    }
}
