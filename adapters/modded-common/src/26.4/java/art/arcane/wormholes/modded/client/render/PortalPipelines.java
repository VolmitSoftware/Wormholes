package art.arcane.wormholes.modded.client.render;

import art.arcane.optics.render.table.FrameTable;
import art.arcane.optics.render.table.LightmapAtlas;
import art.arcane.optics.render.table.ProjectionCameraTable;
import art.arcane.optics.render.table.ProjectionCullTable;
import art.arcane.optics.render.table.ProjectionDrawTable;
import art.arcane.optics.render.table.ProjectionPullTable;
import art.arcane.optics.render.table.ProjectionTable;
import com.mojang.blaze3d.pipeline.PipelineBuilder;
import com.mojang.logging.LogUtils;
import com.mojang.blaze3d.pipeline.PipelineCache;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompareOp;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.ShaderSource;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import net.minecraft.client.renderer.RenderPassLayouts;
import net.minecraft.client.renderer.ShaderManager;
import net.minecraft.client.renderer.SkyRenderer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.pipeline.variant.BlockRenderPipelineVariant;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import org.slf4j.Logger;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.UnaryOperator;

final class PortalPipelines implements AutoCloseable {
    private static final BindGroupLayout PORTAL = BindGroupLayout.builder().withUniform("Portal", UniformType.UNIFORM_BUFFER).build();
    private static final BindGroupLayout SURFACE = BindGroupLayout.builder().withUniform("Surface", UniformType.UNIFORM_BUFFER).build();
    private static final BindGroupLayout FEATHER = BindGroupLayout.builder().withUniform("Feather", UniformType.UNIFORM_BUFFER).build();
    private static final BindGroupLayout TABLE = BindGroupLayout.builder()
        .withUniform(ProjectionTableBuffer.UNIFORM, UniformType.TEXEL_BUFFER, ProjectionTableBuffer.FORMAT).build();
    static final Identifier TABLE_INCLUDE = Identifier.fromNamespaceAndPath("wormholes", "projection_table.glsl");
    static final Identifier FRAME_INCLUDE = Identifier.fromNamespaceAndPath("wormholes", "merged_frame.glsl");
    static final Identifier LIGHTMAP_ATLAS_INCLUDE = Identifier.fromNamespaceAndPath("wormholes", "lightmap_atlas.glsl");
    static final Identifier PULLS_INCLUDE = Identifier.fromNamespaceAndPath("wormholes", "projection_pulls.glsl");
    private static final Logger LOGGER = LogUtils.getLogger();
    /** The push constant of a streamed terrain draw: the section's origin relative to the camera as a vec4. */
    static final int SECTION_OFFSET_BYTES = 16;
    private final EnumMap<ChunkSectionLayer, RenderPipeline> terrain = new EnumMap<>(ChunkSectionLayer.class);
    private final EnumMap<ChunkSectionLayer, RenderPipeline> reflectedTerrain = new EnumMap<>(ChunkSectionLayer.class);
    private final EnumMap<ChunkSectionLayer, RenderPipeline> rgssTerrain = new EnumMap<>(ChunkSectionLayer.class);
    private final EnumMap<ChunkSectionLayer, RenderPipeline> reflectedRgssTerrain = new EnumMap<>(ChunkSectionLayer.class);
    private final RenderPipeline direct = compositePipeline(false, false, true);
    private final RenderPipeline composite;
    private final RenderPipeline compositeShape;
    private final RenderPipeline motion = compositePipeline(false, true);
    private final RenderPipeline motionShape = compositePipeline(true, true);
    private final RenderPipeline feather;
    private final RenderPipeline coating;
    private final RenderPipeline coatingShape;
    private final RenderPipeline layer;
    private final RenderPipeline sceneDepth;
    private final RenderPipeline shadow = shadowPipeline();
    private final RenderPipeline packDepth;
    private final RenderPipeline packRegionProbe;
    private final RenderPipeline sky;
    private final RenderPipeline surface;
    private final RenderPipeline surfaceShape;
    private final RenderPipeline resolve;
    private final EnumMap<ChunkSectionLayer, RenderPipeline> tableTerrain = new EnumMap<>(ChunkSectionLayer.class);
    private final EnumMap<ChunkSectionLayer, RenderPipeline> reflectedTableTerrain = new EnumMap<>(ChunkSectionLayer.class);
    private final EnumMap<ChunkSectionLayer, RenderPipeline> rgssTableTerrain = new EnumMap<>(ChunkSectionLayer.class);
    private final EnumMap<ChunkSectionLayer, RenderPipeline> reflectedRgssTableTerrain = new EnumMap<>(ChunkSectionLayer.class);
    private final RenderPipeline tableComposite;
    private final RenderPipeline tableCompositeShape;
    private final RenderPipeline tableFeather;
    private final RenderPipeline tableCoating;
    private final RenderPipeline tableCoatingShape;
    private final RenderPipeline tableViewDepth;
    private final RenderPipeline tableViewDepthShaped;
    private final GpuFormat colorFormat;
    private final List<RenderPipeline> descriptors;
    private final List<RenderPipeline> tableDescriptors;
    private final Programs compiled;
    private Programs reflectedFeatures;
    private boolean prepared;
    private boolean tablePrepared;
    private boolean tableFailed;
    private boolean closed;

    /** A bank whose view, composite, feather and sky pipelines draw into portal targets of this colour format; the layer pipeline draws into the main target. */
    PortalPipelines(GpuFormat colorFormat) {
        this.colorFormat = colorFormat;
        createTerrain(terrain, reflectedTerrain, false, false);
        createTerrain(rgssTerrain, reflectedRgssTerrain, true, false);
        createTerrain(tableTerrain, reflectedTableTerrain, false, true);
        createTerrain(rgssTableTerrain, reflectedRgssTableTerrain, true, true);
        tableComposite = tableCompositePipeline(false);
        tableCompositeShape = tableCompositePipeline(true);
        tableFeather = tableFeatherPipeline();
        tableCoating = tableCoatingPipeline(false);
        tableCoatingShape = tableCoatingPipeline(true);
        tableViewDepth = tableViewDepthPipeline(false);
        tableViewDepthShaped = tableViewDepthPipeline(true);
        composite = compositePipeline();
        compositeShape = compositeShapePipeline();
        feather = featherPipeline();
        coating = coatingPipeline(false);
        coatingShape = coatingPipeline(true);
        layer = layerPipeline();
        sceneDepth = sceneDepthPipeline();
        packDepth = packDepthPipeline(false);
        packRegionProbe = packDepthPipeline(true);
        sky = skyPipeline();
        surface = surfacePipeline(false);
        surfaceShape = surfacePipeline(true);
        resolve = resolvePipeline();
        List<RenderPipeline> all = new ArrayList<>(17);
        all.addAll(terrain.values());
        all.addAll(reflectedTerrain.values());
        all.addAll(rgssTerrain.values());
        all.addAll(reflectedRgssTerrain.values());
        all.addAll(List.of(direct, composite, compositeShape, feather, layer, sky, sceneDepth, packDepth, packRegionProbe));
        descriptors = List.copyOf(all);
        List<RenderPipeline> table = new ArrayList<>(17);
        table.addAll(tableTerrain.values());
        table.addAll(reflectedTableTerrain.values());
        table.addAll(rgssTableTerrain.values());
        table.addAll(reflectedRgssTableTerrain.values());
        table.addAll(List.of(tableComposite, tableCompositeShape, tableFeather, tableViewDepth, tableViewDepthShaped));
        tableDescriptors = List.copyOf(table);
        compiled = new Programs(UnaryOperator.identity());
    }

    GpuFormat colorFormat() {
        return colorFormat;
    }

    static RenderPipeline compositePipeline() {
        return compositePipeline(false, false);
    }

    static RenderPipeline compositeShapePipeline() {
        return compositePipeline(true, false);
    }

    private static RenderPipeline compositePipeline(boolean shaped, boolean motion) {
        return compositePipeline(shaped, motion, false);
    }

    private static RenderPipeline compositePipeline(boolean shaped, boolean motion, boolean direct) {
        String name = direct ? "portal_direct" : (motion ? "portal_motion" : "portal_composite") + (shaped ? "_shape" : "");
        var bindings = BindGroupLayout.builder().withUniform("Projection", UniformType.UNIFORM_BUFFER)
            .withUniform("DynamicTransforms", UniformType.UNIFORM_BUFFER).withUniform("Sampler0", UniformType.COMBINED_IMAGE_SAMPLER);
        var builder = RenderPipeline.builder().withLocation(Identifier.fromNamespaceAndPath("wormholes", name))
            .withVertexShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_composite"))
            .withFragmentShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_composite"));
        if (shaped) {
            builder.withShaderDefine("PORTAL_SHAPE");
        }
        if (direct) {
            builder.withShaderDefine("PORTAL_DIRECT");
            bindings.withUniform("Sampler1", UniformType.COMBINED_IMAGE_SAMPLER);
        }
        if (motion) {
            builder.withShaderDefine("PORTAL_MOTION");
            bindings.withUniform("Sampler1", UniformType.COMBINED_IMAGE_SAMPLER).withUniform("ViewDepth", UniformType.UNIFORM_BUFFER);
        }
        return builder.withBindGroupLayout(bindings.build()).withBindGroupLayout(PORTAL)
            .withDepthStencilState(DepthStencilState.DEFAULT).withColorTargetState(ColorTargetState.DEFAULT).withCull(false)
            .withVertexBinding(0, shaped ? DefaultVertexFormat.POSITION_TEX : DefaultVertexFormat.POSITION)
            .withPrimitiveTopology(shaped ? PrimitiveTopology.TRIANGLES : PrimitiveTopology.QUADS).build();
    }

    static RenderPipeline featherPipeline() {
        return RenderPipeline.builder().withLocation(Identifier.fromNamespaceAndPath("wormholes", "portal_feather"))
            .withVertexShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_composite")).withFragmentShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_feather"))
            .withShaderDefine("PORTAL_SHAPE")
            .withBindGroupLayout(BindGroupLayout.builder().withUniform("Projection", UniformType.UNIFORM_BUFFER)
                .withUniform("DynamicTransforms", UniformType.UNIFORM_BUFFER).build())
            .withBindGroupLayout(PORTAL).withBindGroupLayout(FEATHER)
            .withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false))
            .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT)).withCull(false)
            .withVertexBinding(0, DefaultVertexFormat.POSITION_TEX).withPrimitiveTopology(PrimitiveTopology.TRIANGLES).build();
    }

    static RenderPipeline coatingPipeline(boolean shaped) {
        RenderPipeline.Builder builder = RenderPipeline.builder()
            .withLocation(Identifier.fromNamespaceAndPath("wormholes", shaped ? "portal_coating_shape" : "portal_coating"))
            .withVertexShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_composite")).withFragmentShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_coating"))
            .withShaderDefine("PORTAL_COATING")
            .withBindGroupLayout(BindGroupLayout.builder().withUniform("Projection", UniformType.UNIFORM_BUFFER)
                .withUniform("DynamicTransforms", UniformType.UNIFORM_BUFFER).build())
            .withBindGroupLayout(PORTAL).withBindGroupLayout(BindGroupLayout.builder().withUniform("Coating", UniformType.UNIFORM_BUFFER).build())
            .withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false))
            .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT)).withCull(false);
        if (shaped) {
            builder.withShaderDefine("PORTAL_SHAPE");
            return builder.withVertexBinding(0, DefaultVertexFormat.POSITION_TEX).withPrimitiveTopology(PrimitiveTopology.TRIANGLES).build();
        }
        return builder.withVertexBinding(0, DefaultVertexFormat.POSITION).withPrimitiveTopology(PrimitiveTopology.QUADS).build();
    }

    /** An aperture drawn from its style surface, read by the aperture-plane position; compiled on first use only. */
    static RenderPipeline surfacePipeline(boolean shaped) {
        RenderPipeline.Builder builder = RenderPipeline.builder()
            .withLocation(Identifier.fromNamespaceAndPath("wormholes", shaped ? "portal_surface_shape" : "portal_surface"))
            .withVertexShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_composite"))
            .withFragmentShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_surface"))
            .withShaderDefine("PORTAL_SURFACE")
            .withBindGroupLayout(BindGroupLayout.builder().withUniform("Projection", UniformType.UNIFORM_BUFFER)
                .withUniform("DynamicTransforms", UniformType.UNIFORM_BUFFER)
                .withUniform("Sampler0", UniformType.COMBINED_IMAGE_SAMPLER).build())
            .withBindGroupLayout(PORTAL).withBindGroupLayout(SURFACE).withDepthStencilState(DepthStencilState.DEFAULT)
            .withColorTargetState(ColorTargetState.DEFAULT).withCull(false);
        if (shaped) {
            builder.withShaderDefine("PORTAL_SHAPE");
            return builder.withVertexBinding(0, DefaultVertexFormat.POSITION_TEX).withPrimitiveTopology(PrimitiveTopology.TRIANGLES).build();
        }
        return builder.withVertexBinding(0, DefaultVertexFormat.POSITION).withPrimitiveTopology(PrimitiveTopology.QUADS).build();
    }

    /** Resolves a rendered view into a style surface, blending over what the surface held by the trail weight. */
    static RenderPipeline resolvePipeline() {
        return RenderPipeline.builder().withLocation(Identifier.fromNamespaceAndPath("wormholes", "portal_surface_resolve"))
            .withVertexShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_layer"))
            .withFragmentShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_surface_resolve"))
            .withBindGroupLayout(BindGroupLayout.builder().withUniform("Resolve", UniformType.UNIFORM_BUFFER)
                .withUniform("Sampler0", UniformType.COMBINED_IMAGE_SAMPLER).build())
            .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT)).withCull(false)
            .withVertexBinding(0, DefaultVertexFormat.POSITION).withPrimitiveTopology(PrimitiveTopology.QUADS).build();
    }

    static RenderPipeline layerPipeline() {
        return RenderPipeline.builder().withLocation(Identifier.fromNamespaceAndPath("wormholes", "portal_layer"))
            .withVertexShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_layer"))
            .withFragmentShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_layer"))
            .withBindGroupLayout(BindGroupLayout.builder().withUniform("Globals", UniformType.UNIFORM_BUFFER)
                .withUniform("Sampler0", UniformType.COMBINED_IMAGE_SAMPLER)
                .withUniform("Sampler1", UniformType.COMBINED_IMAGE_SAMPLER).build())
            .withDepthStencilState(DepthStencilState.DEFAULT).withColorTargetState(ColorTargetState.DEFAULT).withCull(false)
            .withVertexBinding(0, DefaultVertexFormat.POSITION).withPrimitiveTopology(PrimitiveTopology.QUADS).build();
    }

    private static RenderPipeline shadowPipeline() {
        Identifier shader = Identifier.fromNamespaceAndPath("wormholes", "core/portal_shadow");
        return RenderPipeline.builder().withLocation(Identifier.fromNamespaceAndPath("wormholes", "portal_shadow"))
            .withVertexShader(shader).withFragmentShader(shader)
            .withBindGroupLayout(BindGroupLayout.builder().withUniform("ShadowProjection", UniformType.UNIFORM_BUFFER)
                .withUniform("Sampler0", UniformType.COMBINED_IMAGE_SAMPLER).build())
            .withShaderDefine("ALPHA_CUTOUT", BlockRenderPipelineVariant.CUTOUT.alphaCutoutThreshold())
            .withPushConstantSize(SECTION_OFFSET_BYTES).withDepthStencilState(DepthStencilState.DEFAULT)
            .withColorTargetState(ColorTargetState.DEFAULT).withCull(false)
            .withVertexBinding(0, DefaultVertexFormat.BLOCK).withPrimitiveTopology(PrimitiveTopology.QUADS).build();
    }

    CompiledRenderPipeline shadow(RenderPass pass) {
        return compiled(shadow, pass);
    }

    /** A view's scene depth re-projected from its clipped projection to its unclipped one, written over the view before the shading renderer copies its scene. */
    static RenderPipeline sceneDepthPipeline() {
        return RenderPipeline.builder().withLocation(Identifier.fromNamespaceAndPath("wormholes", "portal_scene_depth"))
            .withVertexShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_layer"))
            .withFragmentShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_scene_depth"))
            .withBindGroupLayout(BindGroupLayout.builder().withUniform("SceneDepth", UniformType.UNIFORM_BUFFER)
                .withUniform("Sampler0", UniformType.COMBINED_IMAGE_SAMPLER).build())
            .withDepthStencilState(new DepthStencilState(CompareOp.ALWAYS_PASS, true))
            .withColorTargetState(new ColorTargetState(Optional.empty(), ColorTargetState.WRITE_NONE)).withCull(false)
            .withVertexBinding(0, DefaultVertexFormat.POSITION).withPrimitiveTopology(PrimitiveTopology.QUADS).build();
    }

    /**
     * A shader pack's depth resampled from the region it drew its scene in to the whole main-sized target; the probe variant
     * also marks in colour where the pack drew anything.
     */
    static RenderPipeline packDepthPipeline(boolean probe) {
        RenderPipeline.Builder builder = RenderPipeline.builder()
            .withLocation(Identifier.fromNamespaceAndPath("wormholes", probe ? "portal_pack_region_probe" : "portal_pack_depth"))
            .withVertexShader("core/screentriangle")
            .withFragmentShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_pack_depth"))
            .withBindGroupLayout(BindGroupLayout.builder().withUniform("PackRegion", UniformType.UNIFORM_BUFFER)
                .withUniform("InSampler", UniformType.COMBINED_IMAGE_SAMPLER).build())
            .withDepthStencilState(new DepthStencilState(CompareOp.ALWAYS_PASS, true))
            .withColorTargetState(probe ? ColorTargetState.DEFAULT : new ColorTargetState(Optional.empty(), ColorTargetState.WRITE_NONE))
            .withCull(false).withPrimitiveTopology(PrimitiveTopology.TRIANGLES);
        if (probe) {
            builder.withShaderDefine("PACK_REGION_PROBE");
        }
        return builder.build();
    }

    /** The sky quad is at reversed depth zero. Only shade pixels still clear after opaque terrain. */
    static RenderPipeline skyPipeline() {
        return RenderPipeline.builder().withLocation(Identifier.fromNamespaceAndPath("wormholes", "portal_sky"))
            .withVertexShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_sky"))
            .withFragmentShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_sky"))
            .withBindGroupLayout(BindGroupLayout.builder().withUniform("Projection", UniformType.UNIFORM_BUFFER)
                .withUniform("DynamicTransforms", UniformType.UNIFORM_BUFFER)
                .withUniform("Fog", UniformType.UNIFORM_BUFFER)
                .withUniform("CloudWeather", UniformType.COMBINED_IMAGE_SAMPLER)
                .withUniform("CloudNoise", UniformType.COMBINED_IMAGE_SAMPLER).build())
            .withBindGroupLayout(PORTAL).withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false)).withColorTargetState(ColorTargetState.DEFAULT).withCull(false)
            .withVertexBinding(0, DefaultVertexFormat.POSITION).withPrimitiveTopology(PrimitiveTopology.QUADS).build();
    }

    /** The streamed composite, shaped composite and view depth pipelines that read their projection from the table row the draw pushes. */
    static RenderPipeline tableCompositePipeline(boolean shaped) {
        RenderPipeline.Builder builder = RenderPipeline.builder()
            .withLocation(Identifier.fromNamespaceAndPath("wormholes", shaped ? "portal_composite_shape_table" : "portal_composite_table"))
            .withVertexShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_composite_table"))
            .withFragmentShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_composite_table"))
            .withBindGroupLayout(BindGroupLayout.builder().withUniform("Projection", UniformType.UNIFORM_BUFFER)
                .withUniform("DynamicTransforms", UniformType.UNIFORM_BUFFER)
                .withUniform("Sampler0", UniformType.COMBINED_IMAGE_SAMPLER).build())
            .withBindGroupLayout(TABLE).withPushConstantSize(ProjectionTableBuffer.DRAW_CONSTANT_BYTES)
            .withDepthStencilState(DepthStencilState.DEFAULT).withColorTargetState(ColorTargetState.DEFAULT).withCull(false)
            .withVertexBinding(0, shaped ? DefaultVertexFormat.POSITION_TEX : DefaultVertexFormat.POSITION)
            .withPrimitiveTopology(shaped ? PrimitiveTopology.TRIANGLES : PrimitiveTopology.QUADS);
        if (shaped) {
            builder.withShaderDefine("PORTAL_SHAPE");
        }
        return builder.build();
    }

    static RenderPipeline tableFeatherPipeline() {
        return RenderPipeline.builder().withLocation(Identifier.fromNamespaceAndPath("wormholes", "portal_feather_table"))
            .withVertexShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_composite_table"))
            .withFragmentShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_feather_table"))
            .withShaderDefine("PORTAL_SHAPE")
            .withBindGroupLayout(BindGroupLayout.builder().withUniform("Projection", UniformType.UNIFORM_BUFFER)
                .withUniform("DynamicTransforms", UniformType.UNIFORM_BUFFER).build())
            .withBindGroupLayout(TABLE).withPushConstantSize(ProjectionTableBuffer.DRAW_CONSTANT_BYTES)
            .withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false))
            .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT)).withCull(false)
            .withVertexBinding(0, DefaultVertexFormat.POSITION_TEX).withPrimitiveTopology(PrimitiveTopology.TRIANGLES).build();
    }

    static RenderPipeline tableCoatingPipeline(boolean shaped) {
        RenderPipeline.Builder builder = RenderPipeline.builder()
            .withLocation(Identifier.fromNamespaceAndPath("wormholes", shaped ? "portal_coating_shape_table" : "portal_coating_table"))
            .withVertexShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_composite_table"))
            .withFragmentShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_coating_table"))
            .withShaderDefine("PORTAL_COATING")
            .withBindGroupLayout(BindGroupLayout.builder().withUniform("Projection", UniformType.UNIFORM_BUFFER)
                .withUniform("DynamicTransforms", UniformType.UNIFORM_BUFFER).build())
            .withBindGroupLayout(TABLE).withPushConstantSize(ProjectionTableBuffer.DRAW_CONSTANT_BYTES)
            .withBindGroupLayout(BindGroupLayout.builder().withUniform("Coating", UniformType.UNIFORM_BUFFER).build())
            .withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false))
            .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT)).withCull(false)
            .withVertexBinding(0, shaped ? DefaultVertexFormat.POSITION_TEX : DefaultVertexFormat.POSITION)
            .withPrimitiveTopology(shaped ? PrimitiveTopology.TRIANGLES : PrimitiveTopology.QUADS);
        if (shaped) {
            builder.withShaderDefine("PORTAL_SHAPE");
        }
        return builder.build();
    }

    static RenderPipeline tableViewDepthPipeline(boolean shaped) {
        RenderPipeline.Builder builder = RenderPipeline.builder()
            .withLocation(Identifier.fromNamespaceAndPath("wormholes", shaped ? "pipeline/portal_view_depth_shaped_table" : "pipeline/portal_view_depth_table"))
            .withVertexShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_composite_table"))
            .withFragmentShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_view_depth_table"))
            .withBindGroupLayout(BindGroupLayout.builder().withUniform("Projection", UniformType.UNIFORM_BUFFER)
                .withUniform("DynamicTransforms", UniformType.UNIFORM_BUFFER)
                .withUniform("Sampler0", UniformType.COMBINED_IMAGE_SAMPLER).build())
            .withBindGroupLayout(TABLE).withPushConstantSize(ProjectionTableBuffer.DRAW_CONSTANT_BYTES)
            .withColorTargetState(new ColorTargetState(Optional.empty(), ColorTargetState.WRITE_NONE))
            .withDepthStencilState(new DepthStencilState(CompareOp.ALWAYS_PASS, true)).withCull(false)
            .withVertexBinding(0, shaped ? DefaultVertexFormat.POSITION_TEX : DefaultVertexFormat.POSITION)
            .withPrimitiveTopology(shaped ? PrimitiveTopology.TRIANGLES : PrimitiveTopology.QUADS);
        if (shaped) {
            builder.withShaderDefine("PORTAL_SHAPE");
        }
        return builder.build();
    }

    /**
     * Compiles the table pipelines once; false when they cannot compile on this device, in which case streamed views keep
     * the per-projection pipelines.
     */
    boolean prepareTable() {
        RenderSystem.assertOnRenderThread();
        if (!prepared || closed) {
            throw new IllegalStateException("Portal pipeline bank is not prepared");
        }
        if (tablePrepared || tableFailed) {
            return tablePrepared;
        }
        RenderPassLayout.Subpass view = PortalPasses.layout(colorFormat, GpuFormat.D32_FLOAT).subpass(0);
        RenderPassLayout.Subpass viewDepth = PortalPasses.layout(PortalRenderTargets.VIEW_DEPTH_COLOR, GpuFormat.D32_FLOAT).subpass(0);
        try {
            for (RenderPipeline pipeline : tableDescriptors) {
                RenderPassLayout.Subpass subpass = pipeline == tableViewDepth || pipeline == tableViewDepthShaped ? viewDepth : view;
                if (compiled.get(pipeline, subpass) == null) {
                    throw new IllegalStateException("Could not compile portal pipeline " + pipeline.getLocation());
                }
            }
            tablePrepared = true;
        } catch (RuntimeException failure) {
            tableFailed = true;
            LOGGER.warn("Projection table pipelines did not compile; streamed views use per-projection pipelines", failure);
        }
        return tablePrepared;
    }

    void prepare() {
        RenderSystem.assertOnRenderThread();
        if (closed) {
            throw new IllegalStateException("Portal pipeline bank is closed");
        }
        if (prepared) {
            return;
        }
        try {
            RenderPassLayout.Subpass view = PortalPasses.layout(colorFormat, GpuFormat.D32_FLOAT).subpass(0);
            for (RenderPipeline pipeline : descriptors) {
                RenderPassLayout.Subpass subpass = pipeline == layer || pipeline == direct || pipeline == packDepth || pipeline == packRegionProbe
                    ? RenderPassLayouts.COLOR_DEPTH.subpass(0) : view;
                if (compiled.get(pipeline, subpass) == null) {
                    throw new IllegalStateException("Could not compile portal pipeline " + pipeline.getLocation());
                }
            }
            // A destination sky draws vanilla's sky pipelines into the portal target, whose layout the main sky never uses.
            for (SkyRenderer.SkyElement element : SkyRenderer.SkyElement.values()) {
                RenderSystem.getCompiledPipeline(RenderPipelines.sky(new RenderPipelines.SkyParameters(element)), view);
            }
            prepared = true;
        } catch (RuntimeException | Error failure) {
            try {
                close();
            } catch (RuntimeException cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            throw failure;
        }
    }

    CompiledRenderPipeline layer(RenderPass pass) {
        return compiled(layer, pass);
    }

    CompiledRenderPipeline sky(RenderPass pass) {
        return compiled(sky, pass);
    }

    CompiledRenderPipeline packDepth(boolean probe, RenderPass pass) {
        return compiled(probe ? packRegionProbe : packDepth, pass);
    }

    CompiledRenderPipeline sceneDepth(RenderPass pass) {
        return compiled(sceneDepth, pass);
    }

    CompiledRenderPipeline terrain(ChunkSectionLayer layer, boolean reflected, boolean rgss, RenderPass pass) {
        EnumMap<ChunkSectionLayer, RenderPipeline> bank = rgss
            ? reflected ? reflectedRgssTerrain : rgssTerrain
            : reflected ? reflectedTerrain : terrain;
        return compiled(bank.get(layer), pass);
    }

    CompiledRenderPipeline tableTerrain(ChunkSectionLayer layer, boolean reflected, boolean rgss, RenderPass pass) {
        EnumMap<ChunkSectionLayer, RenderPipeline> bank = rgss
            ? reflected ? reflectedRgssTableTerrain : rgssTableTerrain
            : reflected ? reflectedTableTerrain : tableTerrain;
        return compiled(bank.get(layer), pass);
    }

    CompiledRenderPipeline tableComposite(boolean shaped, RenderPass pass) {
        return compiled(shaped ? tableCompositeShape : tableComposite, pass);
    }

    CompiledRenderPipeline tableFeather(RenderPass pass) {
        return compiled(tableFeather, pass);
    }

    CompiledRenderPipeline tableCoating(boolean shaped, RenderPass pass) {
        return compiled(shaped ? tableCoatingShape : tableCoating, pass);
    }

    CompiledRenderPipeline tableViewDepth(boolean shaped, RenderPass pass) {
        return compiled(shaped ? tableViewDepthShaped : tableViewDepth, pass);
    }

    CompiledRenderPipeline motion(boolean shaped, RenderPass pass) {
        return compiled(shaped ? motionShape : motion, pass);
    }

    CompiledRenderPipeline direct(RenderPass pass) {
        return compiled(direct, pass);
    }

    CompiledRenderPipeline composite(RenderPass pass) {
        return compiled(composite, pass);
    }

    CompiledRenderPipeline compositeShape(RenderPass pass) {
        return compiled(compositeShape, pass);
    }

    CompiledRenderPipeline feather(RenderPass pass) {
        return compiled(feather, pass);
    }

    CompiledRenderPipeline coating(boolean shaped, RenderPass pass) {
        return compiled(shaped ? coatingShape : coating, pass);
    }

    CompiledRenderPipeline surface(boolean shaped, RenderPass pass) {
        return compiled(shaped ? surfaceShape : surface, pass);
    }

    CompiledRenderPipeline resolve(RenderPass pass) {
        return compiled(resolve, pass);
    }

    /**
     * The cache the game's feature pipelines draw from inside a view, or null when the game's own cache serves: the
     * features of a reflected view draw both faces. Each pass layout compiles its own copy, so no colour format copy is needed.
     */
    PipelineCache features(boolean reflected) {
        if (!prepared || closed) {
            throw new IllegalStateException("Portal pipeline bank is not prepared");
        }
        if (!reflected) {
            return null;
        }
        if (reflectedFeatures == null) {
            Map<RenderPipeline, RenderPipeline> variants = new HashMap<>();
            reflectedFeatures = new Programs(pipeline -> variants.computeIfAbsent(pipeline, DerivedPipeline::new));
        }
        return reflectedFeatures;
    }

    static RenderPipeline terrain(String name, RenderPipeline original, boolean rgss, VertexFormat format) {
        return terrain(name, original, rgss, format, false);
    }

    /** A streamed terrain pipeline; a table one cuts with the view clip of the table row the draw pushes instead of the Portal block. */
    static RenderPipeline terrain(String name, RenderPipeline original, boolean rgss, VertexFormat format, boolean table) {
        RenderPipeline.Builder builder = RenderPipeline.builder()
            .withLocation(Identifier.fromNamespaceAndPath("wormholes", "portal_" + name + (rgss ? "_rgss" : "") + (table ? "_table" : "")))
            .withVertexShader(Identifier.fromNamespaceAndPath("wormholes", table ? "core/portal_block_table" : "core/portal_block"))
            .withFragmentShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_block"))
            .withDepthStencilState(original.getDepthStencilState()).withCull(!name.endsWith("_reflected") && original.isCull())
            .withVertexBinding(0, format).withPrimitiveTopology(PrimitiveTopology.QUADS)
            .withColorTargetState(original.getColorTargetStates().getFirst()).withBindGroupLayout(table ? TABLE : PORTAL);
        builder.withPushConstantSize(table ? ProjectionTableBuffer.DRAW_CONSTANT_BYTES : SECTION_OFFSET_BYTES);
        for (BindGroupLayout layout : original.getBindGroupLayouts()) {
            builder.withBindGroupLayout(layout);
        }
        if (!table) {
            builder.withShaderDefine("PORTAL_SHADOW");
            builder.withBindGroupLayout(BindGroupLayout.builder().withUniform("PortalShadow", UniformType.COMBINED_IMAGE_SAMPLER).build());
        }
        if (name.startsWith("cutout")) {
            builder.withShaderDefine("ALPHA_CUTOUT", BlockRenderPipelineVariant.CUTOUT.alphaCutoutThreshold());
        }
        if (rgss) {
            builder.withShaderDefine("USE_RGSS");
        }
        return builder.build();
    }

    static RenderPipeline block(BlockRenderPipelineVariant variant) {
        return RenderPipelines.block(new RenderPipelines.BlockParameters(variant, null));
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        prepared = false;
        tablePrepared = false;
        RuntimeException failure = null;
        try {
            compiled.close();
        } catch (RuntimeException closeFailure) {
            failure = collectFailure(failure, closeFailure);
        }
        if (reflectedFeatures != null) {
            try {
                reflectedFeatures.close();
            } catch (RuntimeException closeFailure) {
                failure = collectFailure(failure, closeFailure);
            }
            reflectedFeatures = null;
        }
        if (failure != null) {
            throw failure;
        }
    }

    private static void createTerrain(EnumMap<ChunkSectionLayer, RenderPipeline> terrain,
                                      EnumMap<ChunkSectionLayer, RenderPipeline> reflectedTerrain, boolean rgss, boolean table) {
        RenderPipeline solid = block(BlockRenderPipelineVariant.SOLID);
        RenderPipeline cutout = block(BlockRenderPipelineVariant.CUTOUT);
        RenderPipeline translucent = block(BlockRenderPipelineVariant.TRANSLUCENT);
        terrain.put(ChunkSectionLayer.SOLID, terrain("solid", solid, rgss, DefaultVertexFormat.BLOCK, table));
        terrain.put(ChunkSectionLayer.CUTOUT, terrain("cutout", cutout, rgss, DefaultVertexFormat.BLOCK, table));
        terrain.put(ChunkSectionLayer.TRANSLUCENT, terrain("translucent", translucent, rgss, DefaultVertexFormat.BLOCK, table));
        reflectedTerrain.put(ChunkSectionLayer.SOLID, terrain("solid_reflected", solid, rgss, DefaultVertexFormat.BLOCK, table));
        reflectedTerrain.put(ChunkSectionLayer.CUTOUT, terrain("cutout_reflected", cutout, rgss, DefaultVertexFormat.BLOCK, table));
        reflectedTerrain.put(ChunkSectionLayer.TRANSLUCENT, terrain("translucent_reflected", translucent, rgss, DefaultVertexFormat.BLOCK, table));
    }

    private CompiledRenderPipeline compiled(RenderPipeline pipeline, RenderPass pass) {
        if (!prepared || closed) {
            throw new IllegalStateException("Portal pipeline bank is not prepared");
        }
        CompiledRenderPipeline result = compiled.get(pipeline, pass.activeSubpass());
        if (result == null) {
            throw new IllegalStateException("Could not compile portal pipeline " + pipeline.getLocation());
        }
        return result;
    }

    private static RuntimeException collectFailure(RuntimeException previous, RuntimeException failure) {
        if (previous == null) {
            return failure;
        }
        if (previous != failure) {
            previous.addSuppressed(failure);
        }
        return previous;
    }

    /**
     * Compiled programs per pass layout. A reflected view's cache compiles the game's feature pipelines as copies with
     * culling off. Closing releases every program and shader include even when one of them fails to close.
     */
    static final class Programs extends PipelineCache {
        private final UnaryOperator<RenderPipeline> variant;
        private final PipelineBuilder builder;
        private final Sources sources;
        private final Map<Key, CompiledRenderPipeline> programs = new LinkedHashMap<>();

        Programs(UnaryOperator<RenderPipeline> variant) {
            this(variant, RenderSystem.getPipelineBuilder(), new Sources(Minecraft.getInstance().getResourceManager()));
        }

        private Programs(UnaryOperator<RenderPipeline> variant, PipelineBuilder builder, Sources sources) {
            super(builder, sources);
            this.variant = variant;
            this.builder = builder;
            this.sources = sources;
        }

        @Override
        public CompiledRenderPipeline get(Key key) {
            Key resolved = new Key(variant.apply(key.pipeline()), key.subpass());
            CompiledRenderPipeline program = programs.get(resolved);
            if (program != null) {
                return program;
            }
            program = builder.compilePipeline(resolved.pipeline(), resolved.subpass(), sources).finishCompile();
            if (program != null) {
                programs.put(resolved, program);
            }
            return program;
        }

        @Override
        public void insert(Key key, CompiledRenderPipeline program) {
            programs.put(new Key(variant.apply(key.pipeline()), key.subpass()), program);
        }

        @Override
        public void clear() {
            RuntimeException failure = null;
            for (CompiledRenderPipeline program : programs.values()) {
                try {
                    program.close();
                } catch (RuntimeException closeFailure) {
                    failure = collectFailure(failure, closeFailure);
                }
            }
            programs.clear();
            if (failure != null) {
                throw failure;
            }
        }

        @Override
        public void close() {
            RuntimeException failure = null;
            try {
                clear();
            } catch (RuntimeException closeFailure) {
                failure = closeFailure;
            }
            try {
                sources.close();
            } catch (RuntimeException closeFailure) {
                failure = collectFailure(failure, closeFailure);
            }
            if (failure != null) {
                throw failure;
            }
        }
    }

    private static final class DerivedPipeline extends RenderPipeline {
        private DerivedPipeline(RenderPipeline source) {
            super(source.getLocation().withSuffix("_wormholes_reflected"), source.getShaders(), source.getShaderDefines(),
                source.getBindGroupLayouts(), source.getColorTargetStates().toArray(ColorTargetState[]::new),
                source.getDepthStencilState(), source.getPolygonMode(), false, source.getVertexFormatBindings().toArray(VertexFormat[]::new),
                source.getPrimitiveTopology(), source.pushConstantSize());
        }
    }

    private static final class Sources implements ShaderSource {
        private final ResourceManager resources;
        private final Map<Identifier, CachedIncludeSource> includes;
        private final Map<String, String> shaders = new HashMap<>();

        private Sources(ResourceManager resources) {
            this.resources = resources;
            includes = new HashMap<>(ShaderManager.listAllIncludes(resources));
            includes.put(TABLE_INCLUDE, CachedIncludeSource.create(TABLE_INCLUDE, ProjectionTable.glsl(ProjectionTableBuffer.UNIFORM)));
            includes.put(FRAME_INCLUDE, CachedIncludeSource.create(FRAME_INCLUDE, FrameTable.glsl(MergedTables.FRAME)
                + ProjectionTable.glslReading("frameProjectionTexel") + ProjectionCameraTable.glslReading("frameCameraTexel")
                + ProjectionDrawTable.glslReading("frameDrawTexel") + ProjectionDrawTable.glslBoundsReading("frameBoundsTexel")
                + ProjectionCullTable.glslReading("frameCullTexel")));
            includes.put(LIGHTMAP_ATLAS_INCLUDE, CachedIncludeSource.create(LIGHTMAP_ATLAS_INCLUDE, LightmapAtlas.glsl()));
            includes.put(PULLS_INCLUDE, CachedIncludeSource.create(PULLS_INCLUDE,
                ProjectionPullTable.glsl(MergedTables.PULLS, MergedTables.SHORT_INDICES, MergedTables.INT_INDICES)));
        }

        @Override
        public String getShader(Identifier id, ShaderType type) {
            String extension = type == ShaderType.VERTEX ? ".vsh" : ".fsh";
            String key = id + extension;
            return shaders.computeIfAbsent(key, ignored -> read(id.withPath("shaders/" + id.getPath() + extension)));
        }

        private String read(Identifier id) {
            try (InputStream input = resources.getResourceOrThrow(id).open()) {
                return new String(input.readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException failure) {
                throw new UncheckedIOException("Could not read portal shader " + id, failure);
            }
        }

        @Override
        public CachedIncludeSource getInclude(Identifier id) {
            return includes.get(id);
        }

        @Override
        public void close() {
            RuntimeException failure = null;
            for (CachedIncludeSource include : includes.values()) {
                try {
                    include.close();
                } catch (RuntimeException closeFailure) {
                    failure = collectFailure(failure, closeFailure);
                }
            }
            includes.clear();
            shaders.clear();
            if (failure != null) {
                throw failure;
            }
        }
    }
}
