package art.arcane.wormholes.modded.client.render.sodium;

import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.wormholes.modded.client.ClientRenderAccess;
import art.arcane.wormholes.modded.client.render.stencil.PipelineBackend;
import art.arcane.wormholes.modded.client.render.stencil.PortalBackends;
import art.arcane.wormholes.modded.client.render.stencil.PortalLayer;
import net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer;
import net.caffeinemc.mods.sodium.client.world.LevelRendererExtension;
import net.minecraft.client.renderer.LevelRenderer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.lwjgl.system.Platform;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class SodiumPortalCompactionTest extends MinecraftTestBase {
    private final SodiumTerrainBackend terrain = SodiumTerrainBackend.INSTANCE;

    @Before
    @After
    public void disconnect() {
        terrain.disconnected();
    }

    @Test
    public void independentShaderRendererAndSubsequentMainPassStayProtectedUntilDisconnect() {
        PipelineBackend pack = mock(PipelineBackend.class);
        when(pack.deferred()).thenReturn(true);
        PortalLayer view = mock(PortalLayer.class);
        when(view.depth()).thenReturn(1);
        try (var backend = mockStatic(PortalBackends.class); var access = mockStatic(ClientRenderAccess.class);
             var os = mockStatic(Platform.class)) {
            access.when(ClientRenderAccess::backendName).thenReturn("OpenGL");
            os.when(Platform::get).thenReturn(Platform.MACOSX);
            backend.when(PortalBackends::pipeline).thenReturn(pack);
            assertFalse(terrain.skipInPlaceCompaction());
            terrain.beginLayer(view);
            assertEquals(0, SodiumLayers.slot());
            assertTrue(terrain.skipInPlaceCompaction());
            terrain.endLayer(view);
            backend.when(PortalBackends::pipeline).thenReturn(PipelineBackend.NONE);
            assertTrue(terrain.skipInPlaceCompaction());
            backend.when(PortalBackends::pipeline).thenReturn(pack);
            assertTrue(terrain.skipInPlaceCompaction());
            for (String name : new String[]{"Metal", "Vulkan", null}) {
                access.when(ClientRenderAccess::backendName).thenReturn(name);
                assertFalse(terrain.skipInPlaceCompaction());
            }
            access.when(ClientRenderAccess::backendName).thenReturn("OpenGL");
            for (Platform other : new Platform[]{Platform.LINUX, Platform.WINDOWS}) {
                os.when(Platform::get).thenReturn(other);
                assertFalse(terrain.skipInPlaceCompaction());
            }
            os.when(Platform::get).thenReturn(Platform.MACOSX);
            assertTrue(terrain.skipInPlaceCompaction());
            terrain.disconnected();
            assertFalse(terrain.skipInPlaceCompaction());
        }
    }

    @Test
    public void arrivalDiscoveryAlsoArmsProtectionWhenNoPortalWasDrawn() {
        LevelRenderer renderer = mock(LevelRenderer.class, withSettings().extraInterfaces(LevelRendererExtension.class));
        SodiumWorldRenderer world = mock(SodiumWorldRenderer.class, withSettings().extraInterfaces(SodiumPortalRenderer.class));
        when(((LevelRendererExtension) renderer).sodium$getWorldRenderer()).thenReturn(world);
        try (var access = mockStatic(ClientRenderAccess.class); var os = mockStatic(Platform.class)) {
            access.when(ClientRenderAccess::backendName).thenReturn("OpenGL");
            os.when(Platform::get).thenReturn(Platform.MACOSX);
            SodiumSectionDiscovery.request(renderer);
            assertTrue(terrain.skipInPlaceCompaction());
            verify((SodiumPortalRenderer) world).wormholes$discoveryArmed(true);
        }
    }
}
