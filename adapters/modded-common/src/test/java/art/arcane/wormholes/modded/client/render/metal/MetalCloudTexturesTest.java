package art.arcane.wormholes.modded.client.render.metal;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.anyInt;
import static org.mockito.Mockito.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class MetalCloudTexturesTest {
    @Test
    public void resourceReloadDoesNotQueueDuplicateWorkOrWaitForAnUnfinishedBake() {
        ArrayDeque<Runnable> tasks = new ArrayDeque<>();
        MetalCloudTextures clouds = new MetalCloudTextures();
        clouds.prepare(tasks::add);
        clouds.prepare(tasks::add);
        assertEquals(2, tasks.size());
        assertFalse(clouds.uploadIfReady());
        clouds.close();
        clouds.prepare(tasks::add);
        assertEquals(4, tasks.size());
        clouds.close();
        assertFalse(clouds.uploadIfReady());
    }

    @Test
    public void theTwoMapsUploadTogetherOnceAndReleaseAllViewsOnClose() {
        ArrayDeque<Runnable> tasks = new ArrayDeque<>();
        MetalCloudTextures clouds = new MetalCloudTextures();
        clouds.prepare(tasks::add);
        tasks.removeLast().run();
        assertFalse(clouds.uploadIfReady());
        tasks.removeFirst().run();
        GpuDevice device = mock(GpuDevice.class);
        CommandEncoder encoder = mock(CommandEncoder.class);
        GpuTexture weather = mock(GpuTexture.class);
        GpuTexture noise = mock(GpuTexture.class);
        GpuTextureView weatherView = mock(GpuTextureView.class);
        GpuTextureView noiseView = mock(GpuTextureView.class);
        when(device.createCommandEncoder()).thenReturn(encoder);
        when(device.createTexture(anyString(), anyInt(), eq(GpuFormat.RGBA8_UNORM), anyInt(), anyInt(), eq(1), anyInt()))
            .thenReturn(weather, noise);
        when(device.createTextureView(weather)).thenReturn(weatherView);
        when(device.createTextureView(noise)).thenReturn(noiseView);
        // Half-precision rounding cases from the Metal 2.0.3 bake kernels. Read before the staging buffer is reused.
        doAnswer(call -> {
            ByteBuffer data = call.getArgument(1);
            int width = call.getArgument(6);
            int height = call.getArgument(7);
            assertEquals(width * height * 4, data.remaining());
            if (width == 512) {
                assertEquals(188, Byte.toUnsignedInt(data.get(71)));
                assertEquals(128, Byte.toUnsignedInt(data.get(206)));
            } else if (width == MetalCloudTextures.ATLAS_SIZE) {
                int first = 4 * (width + 1);
                assertEquals(191, Byte.toUnsignedInt(data.get(first + 48)));
                assertEquals(159, Byte.toUnsignedInt(data.get(first + 68)));
            }
            return null;
        }).when(encoder).writeToTexture(any(GpuTexture.class), any(ByteBuffer.class), anyInt(), anyInt(), anyInt(), anyInt(), anyInt(), anyInt());
        try (var system = mockStatic(RenderSystem.class)) {
            system.when(RenderSystem::getDevice).thenReturn(device);
            assertTrue(clouds.uploadIfReady());
            assertSame(weatherView, clouds.weather());
            assertSame(noiseView, clouds.noise());
            clouds.prepare(tasks::add);
            assertTrue(tasks.isEmpty());
            assertTrue(clouds.uploadIfReady());
            verify(device).createCommandEncoder();
            for (int level = 0; level < 10; level++) {
                int size = 512 >> level;
                verify(encoder).writeToTexture(eq(weather), any(ByteBuffer.class), eq(level), eq(0), eq(0), eq(0), eq(size), eq(size));
            }
            for (int level = 0; level < 7; level++) {
                int size = 64 >> level;
                verify(encoder).writeToTexture(eq(noise), any(ByteBuffer.class), eq(0), eq(0), eq(0),
                    eq(MetalCloudTextures.levelOffset(level)), eq(8 * (size + 2)), eq(Math.ceilDiv(size, 8) * (size + 2)));
            }
        } finally {
            clouds.close();
        }
        clouds.close();
        verify(weatherView).close();
        verify(noiseView).close();
        verify(weather).close();
        verify(noise).close();
        assertFalse(clouds.uploadIfReady());
    }

    @Test
    public void failedNoiseAllocationReleasesWeatherAndKeepsTheSkyUnavailable() {
        MetalCloudTextures clouds = new MetalCloudTextures();
        clouds.prepare(Runnable::run);
        GpuDevice device = mock(GpuDevice.class);
        GpuTexture weather = mock(GpuTexture.class);
        when(device.createTexture(anyString(), anyInt(), eq(GpuFormat.RGBA8_UNORM), anyInt(), anyInt(), eq(1), anyInt()))
            .thenReturn(weather).thenThrow(new IllegalStateException("noise unavailable"));
        try (var system = mockStatic(RenderSystem.class)) {
            system.when(RenderSystem::getDevice).thenReturn(device);
            assertThrows(IllegalStateException.class, clouds::uploadIfReady);
            assertFalse(clouds.uploadIfReady());
            assertNull(clouds.noise());
            assertNull(clouds.weather());
            verify(weather).close();
        }
    }
}
