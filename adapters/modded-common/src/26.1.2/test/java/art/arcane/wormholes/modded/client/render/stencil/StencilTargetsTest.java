package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.optics.render.RenderDevice;
import art.arcane.wormholes.modded.client.render.WormholesRenderers;
import com.mojang.blaze3d.opengl.GlTexture;
import com.mojang.blaze3d.pipeline.MainTarget;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.textures.TextureFormat;
import org.junit.Test;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL30C;
import org.mockito.MockedStatic;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

public class StencilTargetsTest {
    private static final int DEPTH = GL30C.GL_DEPTH_COMPONENT32F;
    private static final int DEPTH_EXTERNAL = GL11C.GL_DEPTH_COMPONENT;
    private static final int DEPTH_TYPE = GL11C.GL_FLOAT;
    private static final int COLOR = GL11C.GL_RGBA8;

    @Test
    public void unrequestedDepthTexturesKeepTheirDepthOnlyFormatAndNeverJoinTheStencilSet() {
        try (MockedStatic<WormholesRenderers> renderers = stencilBackend(true)) {
            GlTexture depth = texture(41, TextureFormat.DEPTH32);
            assertEquals(DEPTH, StencilTargets.internalFormat(TextureFormat.DEPTH32, DEPTH));
            assertEquals(DEPTH_EXTERNAL, StencilTargets.externalFormat(TextureFormat.DEPTH32, DEPTH_EXTERNAL));
            assertEquals(DEPTH_TYPE, StencilTargets.pixelType(TextureFormat.DEPTH32, DEPTH_TYPE));
            StencilTargets.created(depth);
            assertFalse(StencilTargets.available(target(depth)));
        }
    }

    @Test
    public void requestedTargetDepthGetsStencilAndJoinsTheStencilSetUntilDestroyed() {
        try (MockedStatic<WormholesRenderers> renderers = stencilBackend(true)) {
            GlTexture depth = texture(42, TextureFormat.DEPTH32);
            GlTexture color = texture(43, TextureFormat.RGBA8);
            StencilTargets.createTarget(true, () -> {
                assertEquals(GL30C.GL_DEPTH32F_STENCIL8, StencilTargets.internalFormat(TextureFormat.DEPTH32, DEPTH));
                assertEquals(GL30C.GL_DEPTH_STENCIL, StencilTargets.externalFormat(TextureFormat.DEPTH32, DEPTH_EXTERNAL));
                assertEquals(GL30C.GL_FLOAT_32_UNSIGNED_INT_24_8_REV, StencilTargets.pixelType(TextureFormat.DEPTH32, DEPTH_TYPE));
                assertEquals(COLOR, StencilTargets.internalFormat(TextureFormat.RGBA8, COLOR));
                StencilTargets.created(depth);
                StencilTargets.created(color);
            });
            assertEquals(DEPTH, StencilTargets.internalFormat(TextureFormat.DEPTH32, DEPTH));
            assertTrue(StencilTargets.available(target(depth)));
            assertFalse(StencilTargets.available(target(color)));
            StencilTargets.destroyed(42);
            assertFalse(StencilTargets.available(target(depth)));
        }
    }

    @Test
    public void unstenciledTargetsAndBackendsWithoutStencilKeepDepthOnlyFormats() {
        try (MockedStatic<WormholesRenderers> renderers = stencilBackend(true)) {
            StencilTargets.createTarget(false, () -> assertEquals(DEPTH, StencilTargets.internalFormat(TextureFormat.DEPTH32, DEPTH)));
        }
        try (MockedStatic<WormholesRenderers> renderers = stencilBackend(false)) {
            StencilTargets.createTarget(true, () -> assertEquals(DEPTH, StencilTargets.internalFormat(TextureFormat.DEPTH32, DEPTH)));
        }
    }

    @Test
    public void failedTargetCreationEndsTheStencilRequest() {
        try (MockedStatic<WormholesRenderers> renderers = stencilBackend(true)) {
            assertThrows(IllegalStateException.class, () -> StencilTargets.createTarget(true, () -> {
                throw new IllegalStateException("OpenGL error 1285");
            }));
            assertEquals(DEPTH, StencilTargets.internalFormat(TextureFormat.DEPTH32, DEPTH));
        }
    }

    @Test
    public void onlyTheMainTargetAndNumberedPortalLayersRequestStencil() {
        assertTrue(StencilTargets.stencilTarget(mock(MainTarget.class), "Main"));
        assertTrue(StencilTargets.stencilTarget(mock(RenderTarget.class), "Wormholes portal layer 2"));
        assertFalse(StencilTargets.stencilTarget(mock(RenderTarget.class), "Wormholes portal layer"));
        assertFalse(StencilTargets.stencilTarget(mock(RenderTarget.class), "Entity Outline"));
    }

    private static MockedStatic<WormholesRenderers> stencilBackend(boolean stencil) {
        MockedStatic<WormholesRenderers> renderers = mockStatic(WormholesRenderers.class);
        renderers.when(WormholesRenderers::device).thenReturn(stencil ? RenderDevice.OPENGL : RenderDevice.METAL);
        return renderers;
    }

    private static GlTexture texture(int id, TextureFormat format) {
        GlTexture texture = mock(GlTexture.class);
        when(texture.glId()).thenReturn(id);
        when(texture.getFormat()).thenReturn(format);
        return texture;
    }

    private static RenderTarget target(GlTexture depth) {
        RenderTarget target = mock(RenderTarget.class);
        when(target.getDepthTexture()).thenReturn(depth);
        return target;
    }
}
