package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.wormholes.modded.client.render.PortalDepthCopy;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.textures.GpuTexture;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

public class DeferredMarkTest extends MinecraftTestBase {
    @Test
    public void deferredMarkWritesDepthOnlyWhereTheAperturePasses() {
        for (boolean shaped : new boolean[]{false, true}) {
            var mask = StencilPipelines.mask(shaped);
            var mark = StencilPipelines.mark(shaped);
            assertEquals(mask.getDepthStencilState().depthTest(), mark.getDepthStencilState().depthTest());
            assertEquals(mask.getShaders(), mark.getShaders());
            assertTrue(mark.getDepthStencilState().writeDepth());
            assertTrue(StencilPipelines.ALL.contains(mark));
        }
    }

    @Test
    public void onlyFilteredTransitionsInheritThePreviousStencil() {
        GpuDevice device = mock(GpuDevice.class);
        CommandEncoder encoder = mock(CommandEncoder.class);
        when(device.createCommandEncoder()).thenReturn(encoder);
        try (var system = mockStatic(RenderSystem.class);
             var copies = mockConstruction(PortalDepthCopy.class);
             var layers = new LayerCompositor(6)) {
            system.when(RenderSystem::getDevice).thenReturn(device);
            var copy = copies.constructed().getFirst();
            var root = target(641, 359);
            var scaled = target(481, 359);
            var smaller = target(481, 269);
            var nearest = target(481, 269);
            int base = layers.resetStencil(root, null, 0);
            assertEquals(0, base);
            base = layers.resetStencil(scaled, root, base);
            assertEquals(1, base);
            base = layers.resetStencil(smaller, scaled, base);
            assertEquals(2, base);
            base = layers.resetStencil(nearest, smaller, base);
            assertEquals(0, base);
            assertEquals(1, layers.resetStencil(scaled, nearest, base));
            verify(encoder).clearStencilTexture(root.getDepthTexture(), (byte) 0);
            verify(encoder).clearStencilTexture(nearest.getDepthTexture(), (byte) 0);
            verify(copy).copyStencil(root.getDepthTexture(), scaled.getDepthTexture(), 481, 359);
            verify(copy).copyStencil(scaled.getDepthTexture(), smaller.getDepthTexture(), 481, 269);
            verify(copy).copyStencil(nearest.getDepthTexture(), scaled.getDepthTexture(), 481, 359);
            verifyNoMoreInteractions(encoder, copy);
        }
    }

    private static TextureTarget target(int width, int height) {
        var target = mock(TextureTarget.class);
        target.width = width;
        target.height = height;
        when(target.getDepthTexture()).thenReturn(mock(GpuTexture.class));
        return target;
    }
}
