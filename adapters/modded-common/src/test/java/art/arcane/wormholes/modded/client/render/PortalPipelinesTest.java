package art.arcane.wormholes.modded.client.render;

import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import org.junit.Test;
import org.mockito.MockedStatic;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.pipeline.ShaderSource;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderManager;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.server.packs.resources.ResourceManager;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PortalPipelinesTest {
    @Test
    public void nativePipelineBuildersKeepCustomNamespace() {
        for (String name : new String[] {"solid", "cutout", "translucent", "solid_reflected", "cutout_reflected", "translucent_reflected"}) {
            verifyDescriptor(PortalPipelines.terrain(name, RenderPipelines.SOLID_BLOCK, false, DefaultVertexFormat.BLOCK), "portal_" + name);
            verifyDescriptor(PortalPipelines.terrain(name, RenderPipelines.SOLID_BLOCK, true, DefaultVertexFormat.BLOCK), "portal_" + name + "_rgss");
        }
        verifyDescriptor(PortalPipelines.compositePipeline(GpuFormat.RGBA8_UNORM), "portal_composite");
        verifyDescriptor(PortalPipelines.layerPipeline(), "portal_layer");
        verifyDescriptor(PortalPipelines.sceneDepthPipeline(GpuFormat.RGBA8_UNORM), "portal_scene_depth");
    }

    @Test
    public void warmingTerrainUsesTheRetainedExtendedVertexStride() {
        RenderPipeline warming = PortalPipelines.terrain("warming", RenderPipelines.SOLID_BLOCK, false,
            PortalTerrainVertices.FORMAT);
        assertEquals(PortalTerrainVertices.FORMAT, warming.getVertexFormatBinding(0));
    }

    @Test
    public void shapedApertureDrawsTexturedTrianglesWhileFullAperturesKeepQuads() {
        RenderPipeline full = PortalPipelines.compositePipeline(GpuFormat.RGBA8_UNORM);
        assertEquals(DefaultVertexFormat.POSITION, full.getVertexFormatBinding(0));
        assertEquals(PrimitiveTopology.QUADS, full.getPrimitiveTopology());
        RenderPipeline shaped = PortalPipelines.compositeShapePipeline(GpuFormat.RGBA8_UNORM);
        verifyDescriptor(shaped, "portal_composite_shape");
        assertEquals(DefaultVertexFormat.POSITION_TEX, shaped.getVertexFormatBinding(0));
        assertEquals(PrimitiveTopology.TRIANGLES, shaped.getPrimitiveTopology());
        assertTrue(shaped.getShaderDefines().flags().contains("PORTAL_SHAPE"));
        RenderPipeline feather = PortalPipelines.featherPipeline(GpuFormat.RGBA8_UNORM);
        verifyDescriptor(feather, "portal_feather");
        assertEquals(DefaultVertexFormat.POSITION_TEX, feather.getVertexFormatBinding(0));
        assertEquals(PrimitiveTopology.TRIANGLES, feather.getPrimitiveTopology());
        assertFalse(feather.getDepthStencilState().writeDepth());
        assertTrue(feather.getColorTargetStates().getFirst().blendFunction().isPresent());
    }

    @Test
    public void completeBankPreparesBothFilteringStatesOnceAndDrawsUseExactProducts() {
        try (PreparationFixture fixture = new PreparationFixture(-1)) {
            assertThrows(IllegalStateException.class, fixture.bank::composite);
            assertTrue(fixture.descriptors.isEmpty());
            fixture.bank.prepare();
            fixture.bank.prepare();
            assertEquals(18, fixture.descriptors.size());
            assertEquals(18, fixture.products.size());
            int rgss = 0;
            int reflected = 0;
            int cutout = 0;
            for (RenderPipeline descriptor : fixture.descriptors) {
                if (descriptor.getShaderDefines().flags().contains("USE_RGSS")) {
                    rgss++;
                }
                if (descriptor.getLocation().getPath().contains("_reflected")) {
                    reflected++;
                    assertFalse(descriptor.isCull());
                }
                if (descriptor.getShaderDefines().values().containsKey("ALPHA_CUTOUT")) {
                    assertEquals("0.5", descriptor.getShaderDefines().values().get("ALPHA_CUTOUT"));
                    cutout++;
                }
            }
            assertEquals(6, rgss);
            assertEquals(6, reflected);
            assertEquals(4, cutout);
            for (boolean filtering : new boolean[] {false, true, false}) {
                for (boolean reflection : new boolean[] {false, true}) {
                    for (ChunkSectionLayer layer : ChunkSectionLayer.values()) {
                        String name = switch (layer) {
                            case SOLID -> "solid";
                            case CUTOUT -> "cutout";
                            case TRANSLUCENT -> "translucent";
                        };
                        String path = "portal_" + name + (reflection ? "_reflected" : "") + (filtering ? "_rgss" : "");
                        assertSame(fixture.product(path), fixture.bank.terrain(layer, reflection, filtering));
                    }
                }
            }
            assertSame(fixture.product("portal_composite"), fixture.bank.composite());
            assertSame(fixture.product("portal_composite_shape"), fixture.bank.compositeShape());
            assertSame(fixture.product("portal_feather"), fixture.bank.feather());
            assertSame(fixture.product("portal_layer"), fixture.bank.layer());
            assertSame(fixture.product("portal_scene_depth"), fixture.bank.sceneDepth());
            assertEquals(18, fixture.descriptors.size());
            fixture.bank.close();
            fixture.bank.close();
            for (CompiledRenderPipeline product : fixture.products.values()) {
                verify(product, times(1)).close();
            }
            verify(fixture.include, times(1)).close();
            assertThrows(IllegalStateException.class, fixture.bank::composite);
        }
    }

    @Test
    public void shadowCastersShareTheTerrainOffsetAndMotionIsOnlyCompiledOnDemand() {
        try (PreparationFixture fixture = new PreparationFixture(-1)) {
            fixture.bank.prepare();
            assertFalse(fixture.descriptors.stream().anyMatch(pipeline -> pipeline.getShaderDefines().flags().contains("PORTAL_MOTION")));
            fixture.bank.shadow();
            RenderPipeline shadow = fixture.descriptors.getLast();
            verifyDescriptor(shadow, "portal_shadow");
            assertEquals(PortalPipelines.SECTION_OFFSET_BYTES, shadow.pushConstantSize());
            assertEquals(GpuFormat.R32_FLOAT, shadow.getColorTargetStates().getFirst().format());
            for (RenderPipeline pipeline : fixture.descriptors) {
                if (pipeline.getShaderDefines().flags().contains("PORTAL_SHADOW")) {
                    assertEquals(shadow.pushConstantSize(), pipeline.pushConstantSize());
                }
            }
            for (boolean shaped : new boolean[]{false, true}) {
                CompiledRenderPipeline motion = fixture.bank.motion(shaped);
                RenderPipeline descriptor = fixture.descriptors.getLast();
                verifyDescriptor(descriptor, shaped ? "portal_motion_shape" : "portal_motion");
                assertTrue(descriptor.getShaderDefines().flags().contains("PORTAL_MOTION"));
                assertEquals(shaped, descriptor.getShaderDefines().flags().contains("PORTAL_SHAPE"));
                assertSame(motion, fixture.bank.motion(shaped));
            }
        }
    }

    @Test
    public void failedPreparationDisposesPartialProductsAndCannotCompileAgain() {
        try (PreparationFixture fixture = new PreparationFixture(3)) {
            assertThrows(IllegalStateException.class, fixture.bank::prepare);
            assertEquals(4, fixture.descriptors.size());
            assertEquals(3, fixture.products.size());
            for (CompiledRenderPipeline product : fixture.products.values()) {
                verify(product, times(1)).close();
            }
            verify(fixture.include, times(1)).close();
            assertThrows(IllegalStateException.class, fixture.bank::prepare);
            assertThrows(IllegalStateException.class, fixture.bank::layer);
            fixture.bank.close();
            assertEquals(4, fixture.descriptors.size());
            verify(fixture.include, times(1)).close();
        }
    }

    @Test
    public void closeFailureStillDisposesEveryOtherProgramAndShaderIncludeOnce() {
        try (PreparationFixture fixture = new PreparationFixture(-1)) {
            fixture.bank.prepare();
            CompiledRenderPipeline first = fixture.products.values().iterator().next();
            doThrow(new IllegalStateException("program close failure")).when(first).close();
            assertThrows(IllegalStateException.class, fixture.bank::close);
            fixture.bank.close();
            for (CompiledRenderPipeline product : fixture.products.values()) {
                verify(product, times(1)).close();
            }
            verify(fixture.include, times(1)).close();
        }
    }

    private static final class PreparationFixture implements AutoCloseable {
        private final GpuDevice device = mock(GpuDevice.class);
        private final ShaderSource.CachedIncludeSource include = mock(ShaderSource.CachedIncludeSource.class);
        private final List<RenderPipeline> descriptors = new ArrayList<>();
        private final Map<RenderPipeline, CompiledRenderPipeline> products = new IdentityHashMap<>();
        private final MockedStatic<RenderSystem> renderSystem = mockStatic(RenderSystem.class);
        private final MockedStatic<Minecraft> minecraft = mockStatic(Minecraft.class);
        private final MockedStatic<ShaderManager> shaderManager = mockStatic(ShaderManager.class);
        private final PortalPipelines bank;

        private PreparationFixture(int failureIndex) {
            Minecraft client = mock(Minecraft.class);
            ResourceManager resources = mock(ResourceManager.class);
            minecraft.when(Minecraft::getInstance).thenReturn(client);
            when(client.getResourceManager()).thenReturn(resources);
            renderSystem.when(RenderSystem::getDevice).thenReturn(device);
            Map<Identifier, ShaderSource.CachedIncludeSource> includes = new HashMap<>();
            includes.put(Identifier.fromNamespaceAndPath("wormholes", "test"), include);
            shaderManager.when(() -> ShaderManager.listAllIncludes(resources)).thenReturn(includes);
            when(device.compilePipeline(any(RenderPipeline.class), any(ShaderSource.class), any(Executor.class))).thenAnswer(invocation -> {
                RenderPipeline descriptor = invocation.getArgument(0);
                int index = descriptors.size();
                descriptors.add(descriptor);
                CompiledRenderPipeline.Pending pending = mock(CompiledRenderPipeline.Pending.class);
                if (index != failureIndex) {
                    CompiledRenderPipeline product = mock(CompiledRenderPipeline.class);
                    products.put(descriptor, product);
                    when(pending.finishCompile()).thenReturn(product);
                }
                return CompletableFuture.completedFuture(pending);
            });
            bank = new PortalPipelines(GpuFormat.RGBA8_UNORM);
        }

        private CompiledRenderPipeline product(String path) {
            for (RenderPipeline descriptor : descriptors) {
                if (descriptor.getLocation().getPath().equals(path)) {
                    return products.get(descriptor);
                }
            }
            throw new IllegalArgumentException(path);
        }

        @Override
        public void close() {
            bank.close();
            shaderManager.close();
            minecraft.close();
            renderSystem.close();
        }
    }

    private static void verifyDescriptor(RenderPipeline pipeline, String path) {
        assertEquals("wormholes", pipeline.getLocation().getNamespace());
        assertEquals(path, pipeline.getLocation().getPath());
        for (Identifier shader : pipeline.getShaders().values()) {
            assertEquals("wormholes", shader.getNamespace());
        }
    }
}
