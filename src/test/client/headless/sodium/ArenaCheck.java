package net.caffeinemc.mods.sodium.client.gpu.arena;

import art.arcane.wormholes.modded.client.ClientRenderAccess;
import art.arcane.wormholes.modded.client.render.sodium.SodiumLayers;
import art.arcane.wormholes.modded.client.render.sodium.SodiumTerrainBackend;
import art.arcane.wormholes.modded.client.render.stencil.PipelineBackend;
import art.arcane.wormholes.modded.client.render.stencil.PortalBackends;
import art.arcane.wormholes.modded.client.render.stencil.PortalLayer;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.device.GpuDevice;
import org.lwjgl.system.Platform;

import static org.mockito.Mockito.*;

/** Use Sodium's own allocation, fragmentation and relocation logic. Stop at the command encoder. */
public final class ArenaCheck {
    private static int copies() {
        var encoder = RenderSystem.getDevice().createCommandEncoder();
        clearInvocations(encoder);
        var arena = new SharedBufferArena(mock(ArenaAggregator.class), mock(GpuBuffer.class, RETURNS_DEEP_STUBS), 4096, 4);
        var owner = new RegionAllocatorHandle(null, mock(RegionAllocatorHandle.AllocationChangeConsumer.class), arena);
        var segments = new BufferSegment[32];
        for (int i = 0; i < segments.length; i++) segments[i] = arena.alloc(128, owner, i);
        for (int i = 0; i < segments.length; i += 2) arena.free(segments[i]);
        var budget = new ArenaAggregator.DefragBudget(128, 65536);
        budget.setupElementCopy(4);
        for (int i = 0; i < 8; i++) arena.defragmentIncremental(budget);
        for (int i = 1; i < segments.length; i += 2) arena.free(segments[i]);
        if (arena.getUsed() != 0 || arena.alloc(4096, owner, 0) == null) throw new AssertionError("Free segments did not merge");
        verify(encoder, times(budget.getUsedCopyCount())).copyToBuffer(any(), any());
        return budget.getUsedCopyCount();
    }

    public static void run() {
        var device = mock(GpuDevice.class, RETURNS_DEEP_STUBS);
        var shaders = mock(PipelineBackend.class);
        when(shaders.deferred()).thenReturn(true);
        var layer = mock(PortalLayer.class);
        when(layer.depth()).thenReturn(1);
        try (var render = mockStatic(RenderSystem.class);
             var backend = mockStatic(PortalBackends.class);
             var access = mockStatic(ClientRenderAccess.class);
             var os = mockStatic(Platform.class)) {
            render.when(RenderSystem::getDevice).thenReturn(device);
            access.when(ClientRenderAccess::backendName).thenReturn("OpenGL");
            os.when(Platform::get).thenReturn(Platform.MACOSX);
            int before = copies();
            if (before == 0) throw new AssertionError("Unrelated terrain was never compacted");
            backend.when(PortalBackends::pipeline).thenReturn(shaders);
            var terrain = SodiumTerrainBackend.INSTANCE;
            terrain.beginLayer(layer);
            if (SodiumLayers.slot() != 0) throw new AssertionError("Expected an independent shader renderer");
            int destination = copies();
            terrain.endLayer(layer);
            backend.when(PortalBackends::pipeline).thenReturn(PipelineBackend.NONE);
            int main = copies();
            backend.when(PortalBackends::pipeline).thenReturn(shaders);
            int reloaded = copies();
            access.when(ClientRenderAccess::backendName).thenReturn("Vulkan");
            int vulkan = copies();
            access.when(ClientRenderAccess::backendName).thenReturn("OpenGL");
            os.when(Platform::get).thenReturn(Platform.LINUX);
            int linux = copies();
            if (destination + main + reloaded != 0 || vulkan == 0 || linux == 0) {
                throw new AssertionError("Unexpected relocation destination=" + destination + " main=" + main + " reloaded=" + reloaded);
            }
            os.when(Platform::get).thenReturn(Platform.MACOSX);
            terrain.disconnected();
            int next = copies();
            if (next != before) throw new AssertionError("Next connection lost compaction");
            System.out.printf("PASS Sodium copies before=%d destination=%d main=%d reloaded=%d Vulkan=%d Linux=%d next=%d%n",
                before, destination, main, reloaded, vulkan, linux, next);
        }
    }
}
