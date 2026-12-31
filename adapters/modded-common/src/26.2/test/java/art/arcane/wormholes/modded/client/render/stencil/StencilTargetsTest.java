package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.optics.render.RenderDevice;
import art.arcane.wormholes.modded.client.render.WormholesRenderers;
import com.mojang.blaze3d.GpuFormat;
import com.mojang.blaze3d.pipeline.MainTarget;
import com.mojang.blaze3d.pipeline.RenderTarget;
import org.junit.Test;
import org.mockito.MockedStatic;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;

public class StencilTargetsTest {
    @Test
    public void theMainTargetAndNumberedPortalLayersRequestStencilWhenTheirBuffersAreRecreated() {
        assertTrue(StencilTargets.stencilTarget(mock(MainTarget.class), "Main"));
        assertTrue(StencilTargets.stencilTarget(mock(RenderTarget.class), "Wormholes portal layer 2"));
        assertFalse(StencilTargets.stencilTarget(mock(RenderTarget.class), "Wormholes portal layer"));
        assertFalse(StencilTargets.stencilTarget(mock(RenderTarget.class), "Entity Outline"));
    }

    @Test
    public void requestedDepthGainsStencilOnlyOnStencilBackends() {
        try (MockedStatic<WormholesRenderers> renderers = mockStatic(WormholesRenderers.class)) {
            renderers.when(WormholesRenderers::device).thenReturn(RenderDevice.OPENGL);
            assertEquals(GpuFormat.D32_FLOAT_S8_UINT, StencilTargets.depthFormat(GpuFormat.D32_FLOAT));
            assertEquals(GpuFormat.RGBA8_UNORM, StencilTargets.depthFormat(GpuFormat.RGBA8_UNORM));
            renderers.when(WormholesRenderers::device).thenReturn(RenderDevice.METAL);
            assertEquals(GpuFormat.D32_FLOAT, StencilTargets.depthFormat(GpuFormat.D32_FLOAT));
        }
    }
}
