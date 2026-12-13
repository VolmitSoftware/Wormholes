package art.arcane.wormholes.modded.client.render;

import com.mojang.blaze3d.pipeline.PipelineCache;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompareOp;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.ShaderSource;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.ShaderManager;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.Util;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

final class PortalPipelines implements AutoCloseable {
    private static final BindGroupLayout PORTAL = BindGroupLayout.builder().withUniform("Portal", UniformType.UNIFORM_BUFFER).build();
    private static final BindGroupLayout FEATHER = BindGroupLayout.builder().withUniform("Feather", UniformType.UNIFORM_BUFFER).build();
    private static final BindGroupLayout SURFACE = BindGroupLayout.builder().withUniform("Surface", UniformType.UNIFORM_BUFFER).build();
    private static final BindGroupLayout COATING = BindGroupLayout.builder().withUniform("Coating", UniformType.UNIFORM_BUFFER).build();
    private final EnumMap<ChunkSectionLayer, RenderPipeline> terrain = new EnumMap<>(ChunkSectionLayer.class);
    private final EnumMap<ChunkSectionLayer, RenderPipeline> reflectedTerrain = new EnumMap<>(ChunkSectionLayer.class);
    private final EnumMap<ChunkSectionLayer, RenderPipeline> rgssTerrain = new EnumMap<>(ChunkSectionLayer.class);
    private final EnumMap<ChunkSectionLayer, RenderPipeline> reflectedRgssTerrain = new EnumMap<>(ChunkSectionLayer.class);
    private final RenderPipeline composite;
    private final RenderPipeline compositeShape;
    private final RenderPipeline motion;
    private final RenderPipeline motionShape;
    private final RenderPipeline feather;
    private final RenderPipeline coating;
    private final RenderPipeline coatingShape;
    private final RenderPipeline layer;
    static final int SECTION_OFFSET_BYTES = 16;
    private final RenderPipeline shadow = shadowPipeline();
    private final RenderPipeline sceneDepth;
    private final RenderPipeline sky;
    private final RenderPipeline surface;
    private final RenderPipeline surfaceShape;
    private final RenderPipeline surfaceDepth;
    private final RenderPipeline surfaceDepthShape;
    private final RenderPipeline resolve;
    private final GpuFormat colorFormat;
    private final Sources sources;
    private final GpuDevice device;
    private final List<RenderPipeline> descriptors;
    private final Map<RenderPipeline, CompiledRenderPipeline> compiled = new IdentityHashMap<>(16);
    private DerivedCache features;
    private DerivedCache reflectedFeatures;
    private boolean prepared;
    private boolean closed;

    /** A bank whose view, composite, feather and sky pipelines draw into portal targets of this colour format; the layer pipeline draws into the main target. */
    PortalPipelines(GpuFormat colorFormat) {
        this.colorFormat = colorFormat;
        createTerrain(terrain, reflectedTerrain, false, colorFormat);
        createTerrain(rgssTerrain, reflectedRgssTerrain, true, colorFormat);
        composite = compositePipeline(colorFormat);
        compositeShape = compositeShapePipeline(colorFormat);
        motion = compositePipeline(colorFormat, false, true);
        motionShape = compositePipeline(colorFormat, true, true);
        feather = featherPipeline(colorFormat);
        coating = coatingPipeline(colorFormat, false);
        coatingShape = coatingPipeline(colorFormat, true);
        layer = layerPipeline();
        sceneDepth = sceneDepthPipeline(colorFormat);
        sky = skyPipeline(colorFormat);
        surface = surfacePipeline("portal_surface", target(ColorTargetState.DEFAULT, colorFormat), DepthStencilState.DEFAULT, false);
        surfaceShape = surfacePipeline("portal_surface", target(ColorTargetState.DEFAULT, colorFormat), DepthStencilState.DEFAULT, true);
        surfaceDepth = surfacePipeline("portal_surface_depth", PLANE_DEPTH_COLOR, new DepthStencilState(CompareOp.ALWAYS_PASS, true), false);
        surfaceDepthShape = surfacePipeline("portal_surface_depth", PLANE_DEPTH_COLOR, new DepthStencilState(CompareOp.ALWAYS_PASS, true), true);
        resolve = resolvePipeline(colorFormat);
        List<RenderPipeline> all = new ArrayList<>(17);
        all.addAll(terrain.values());
        all.addAll(reflectedTerrain.values());
        all.addAll(rgssTerrain.values());
        all.addAll(reflectedRgssTerrain.values());
        all.addAll(List.of(composite, compositeShape, feather, layer, sky, sceneDepth));
        descriptors = List.copyOf(all);
        device = RenderSystem.getDevice();
        sources = new Sources(Minecraft.getInstance().getResourceManager());
    }

    GpuFormat colorFormat() {
        return colorFormat;
    }

    static RenderPipeline compositePipeline(GpuFormat colorFormat) {
        return compositePipeline(colorFormat, false, false);
    }

    static RenderPipeline compositeShapePipeline(GpuFormat colorFormat) {
        return compositePipeline(colorFormat, true, false);
    }

    private static RenderPipeline compositePipeline(GpuFormat colorFormat, boolean shaped, boolean motion) {
        String name = (motion ? "portal_motion" : "portal_composite") + (shaped ? "_shape" : "");
        var bindings = BindGroupLayout.builder().withUniform("Projection", UniformType.UNIFORM_BUFFER)
            .withUniform("DynamicTransforms", UniformType.UNIFORM_BUFFER).withUniform("Sampler0", UniformType.COMBINED_IMAGE_SAMPLER);
        var builder = RenderPipeline.builder().withLocation(Identifier.fromNamespaceAndPath("wormholes", name))
            .withVertexShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_composite"))
            .withFragmentShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_composite"));
        if (shaped) {
            builder.withShaderDefine("PORTAL_SHAPE");
        }
        if (motion) {
            builder.withShaderDefine("PORTAL_MOTION");
            bindings.withUniform("Sampler1", UniformType.COMBINED_IMAGE_SAMPLER).withUniform("ViewDepth", UniformType.UNIFORM_BUFFER);
        }
        return builder.withBindGroupLayout(bindings.build()).withBindGroupLayout(PORTAL)
            .withDepthStencilState(DepthStencilState.DEFAULT).withColorTargetState(target(ColorTargetState.DEFAULT, colorFormat)).withCull(false)
            .withVertexBinding(0, shaped ? DefaultVertexFormat.POSITION_TEX : DefaultVertexFormat.POSITION)
            .withPrimitiveTopology(shaped ? PrimitiveTopology.TRIANGLES : PrimitiveTopology.QUADS).build();
    }

    static RenderPipeline featherPipeline(GpuFormat colorFormat) {
        return RenderPipeline.builder().withLocation(Identifier.fromNamespaceAndPath("wormholes", "portal_feather"))
            .withVertexShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_composite")).withFragmentShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_feather"))
            .withShaderDefine("PORTAL_SHAPE")
            .withBindGroupLayout(BindGroupLayout.builder().withUniform("Projection", UniformType.UNIFORM_BUFFER)
                .withUniform("DynamicTransforms", UniformType.UNIFORM_BUFFER).build())
            .withBindGroupLayout(PORTAL).withBindGroupLayout(FEATHER)
            .withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false))
            .withColorTargetState(target(new ColorTargetState(BlendFunction.TRANSLUCENT), colorFormat)).withCull(false)
            .withVertexBinding(0, DefaultVertexFormat.POSITION_TEX).withPrimitiveTopology(PrimitiveTopology.TRIANGLES).build();
    }

    static RenderPipeline coatingPipeline(GpuFormat colorFormat, boolean shaped) {
        RenderPipeline.Builder builder = RenderPipeline.builder()
            .withLocation(Identifier.fromNamespaceAndPath("wormholes", shaped ? "portal_coating_shape" : "portal_coating"))
            .withVertexShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_composite")).withFragmentShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_coating"))
            .withShaderDefine("PORTAL_COATING")
            .withBindGroupLayout(BindGroupLayout.builder().withUniform("Projection", UniformType.UNIFORM_BUFFER)
                .withUniform("DynamicTransforms", UniformType.UNIFORM_BUFFER).build())
            .withBindGroupLayout(PORTAL).withBindGroupLayout(COATING)
            .withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false))
            .withColorTargetState(target(new ColorTargetState(BlendFunction.TRANSLUCENT), colorFormat)).withCull(false);
        if (shaped) {
            builder.withShaderDefine("PORTAL_SHAPE");
            return builder.withVertexBinding(0, DefaultVertexFormat.POSITION_TEX).withPrimitiveTopology(PrimitiveTopology.TRIANGLES).build();
        }
        return builder.withVertexBinding(0, DefaultVertexFormat.POSITION).withPrimitiveTopology(PrimitiveTopology.QUADS).build();
    }

    /** The view depth target's colour, which a plane-depth draw leaves alone. */
    private static final ColorTargetState PLANE_DEPTH_COLOR = new ColorTargetState(Optional.empty(), GpuFormat.RGBA8_UNORM,
        ColorTargetState.WRITE_NONE);

    /** An aperture drawn from its style surface, read by the aperture-plane position; compiled on first use only. */
    static RenderPipeline surfacePipeline(String name, ColorTargetState color, DepthStencilState depth, boolean shaped) {
        RenderPipeline.Builder builder = RenderPipeline.builder()
            .withLocation(Identifier.fromNamespaceAndPath("wormholes", name + (shaped ? "_shape" : "")))
            .withVertexShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_composite"))
            .withFragmentShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_surface"))
            .withShaderDefine("PORTAL_SURFACE")
            .withBindGroupLayout(BindGroupLayout.builder().withUniform("Projection", UniformType.UNIFORM_BUFFER)
                .withUniform("DynamicTransforms", UniformType.UNIFORM_BUFFER)
                .withUniform("Sampler0", UniformType.COMBINED_IMAGE_SAMPLER).build())
            .withBindGroupLayout(PORTAL).withBindGroupLayout(SURFACE).withDepthStencilState(depth)
            .withColorTargetState(color).withCull(false);
        if (shaped) {
            builder.withShaderDefine("PORTAL_SHAPE");
            return builder.withVertexBinding(0, DefaultVertexFormat.POSITION_TEX).withPrimitiveTopology(PrimitiveTopology.TRIANGLES).build();
        }
        return builder.withVertexBinding(0, DefaultVertexFormat.POSITION).withPrimitiveTopology(PrimitiveTopology.QUADS).build();
    }

    /** Resolves a rendered view into a style surface, blending over what the surface held by the trail weight. */
    static RenderPipeline resolvePipeline(GpuFormat colorFormat) {
        return RenderPipeline.builder().withLocation(Identifier.fromNamespaceAndPath("wormholes", "portal_surface_resolve"))
            .withVertexShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_layer"))
            .withFragmentShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_surface_resolve"))
            .withBindGroupLayout(BindGroupLayout.builder().withUniform("Resolve", UniformType.UNIFORM_BUFFER)
                .withUniform("Sampler0", UniformType.COMBINED_IMAGE_SAMPLER).build())
            .withColorTargetState(target(new ColorTargetState(BlendFunction.TRANSLUCENT), colorFormat)).withDepthStencilState(Optional.empty())
            .withCull(false).withVertexBinding(0, DefaultVertexFormat.POSITION).withPrimitiveTopology(PrimitiveTopology.QUADS).build();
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

    /** A view's scene depth re-projected from its clipped projection to its unclipped one, written over the view before the shading renderer copies its scene. */
    static RenderPipeline sceneDepthPipeline(GpuFormat colorFormat) {
        return RenderPipeline.builder().withLocation(Identifier.fromNamespaceAndPath("wormholes", "portal_scene_depth"))
            .withVertexShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_layer"))
            .withFragmentShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_scene_depth"))
            .withBindGroupLayout(BindGroupLayout.builder().withUniform("SceneDepth", UniformType.UNIFORM_BUFFER)
                .withUniform("Sampler0", UniformType.COMBINED_IMAGE_SAMPLER).build())
            .withDepthStencilState(new DepthStencilState(CompareOp.ALWAYS_PASS, true))
            .withColorTargetState(new ColorTargetState(Optional.empty(), colorFormat, ColorTargetState.WRITE_NONE)).withCull(false)
            .withVertexBinding(0, DefaultVertexFormat.POSITION).withPrimitiveTopology(PrimitiveTopology.QUADS).build();
    }

    private static RenderPipeline shadowPipeline() {
        Identifier shader = Identifier.fromNamespaceAndPath("wormholes", "core/portal_shadow");
        return RenderPipeline.builder().withLocation(Identifier.fromNamespaceAndPath("wormholes", "portal_shadow"))
            .withVertexShader(shader).withFragmentShader(shader)
            .withBindGroupLayout(BindGroupLayout.builder().withUniform("ShadowProjection", UniformType.UNIFORM_BUFFER)
                .withUniform("Sampler0", UniformType.COMBINED_IMAGE_SAMPLER).build())
            .withShaderDefine("ALPHA_CUTOUT", Float.parseFloat(RenderPipelines.CUTOUT_BLOCK.getShaderDefines().values().get("ALPHA_CUTOUT")))
            .withPushConstantSize(SECTION_OFFSET_BYTES).withDepthStencilState(DepthStencilState.DEFAULT)
            .withColorTargetState(target(ColorTargetState.DEFAULT, GpuFormat.R32_FLOAT)).withCull(false)
            .withVertexBinding(0, DefaultVertexFormat.BLOCK).withPrimitiveTopology(PrimitiveTopology.QUADS).build();
    }

    CompiledRenderPipeline shadow() {
        return lazy(shadow);
    }

    /** The sky quad sits at reversed depth zero, shading only pixels still clear after opaque terrain. */
    static RenderPipeline skyPipeline(GpuFormat colorFormat) {
        return RenderPipeline.builder().withLocation(Identifier.fromNamespaceAndPath("wormholes", "portal_sky"))
            .withVertexShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_sky"))
            .withFragmentShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_sky"))
            .withBindGroupLayout(BindGroupLayout.builder().withUniform("Projection", UniformType.UNIFORM_BUFFER)
                .withUniform("DynamicTransforms", UniformType.UNIFORM_BUFFER)
                .withUniform("Fog", UniformType.UNIFORM_BUFFER)
                .withUniform("CloudWeather", UniformType.COMBINED_IMAGE_SAMPLER)
                .withUniform("CloudNoise", UniformType.COMBINED_IMAGE_SAMPLER).build())
            .withBindGroupLayout(PORTAL).withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false)).withColorTargetState(target(ColorTargetState.DEFAULT, colorFormat)).withCull(false)
            .withVertexBinding(0, DefaultVertexFormat.POSITION).withPrimitiveTopology(PrimitiveTopology.QUADS).build();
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
            for (RenderPipeline pipeline : descriptors) {
                CompiledRenderPipeline result = device.compilePipeline(pipeline, sources, Util.backgroundExecutor()).join().finishCompile();
                if (result == null) {
                    throw new IllegalStateException("Could not compile portal pipeline " + pipeline.getLocation());
                }
                compiled.put(pipeline, result);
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

    CompiledRenderPipeline layer() {
        return compiled(layer);
    }

    CompiledRenderPipeline sky() {
        return compiled(sky);
    }

    CompiledRenderPipeline sceneDepth() {
        return compiled(sceneDepth);
    }

    CompiledRenderPipeline terrain(ChunkSectionLayer layer, boolean reflected, boolean rgss) {
        EnumMap<ChunkSectionLayer, RenderPipeline> bank = rgss
            ? reflected ? reflectedRgssTerrain : rgssTerrain
            : reflected ? reflectedTerrain : terrain;
        return compiled(bank.get(layer));
    }

    CompiledRenderPipeline composite() {
        return compiled(composite);
    }

    CompiledRenderPipeline compositeShape() {
        return compiled(compositeShape);
    }

    CompiledRenderPipeline motion(boolean shaped) {
        return lazy(shaped ? motionShape : motion);
    }

    CompiledRenderPipeline feather() {
        return compiled(feather);
    }

    /** Compiled on first use, so banks that never draw a coated mirror never build it. */
    CompiledRenderPipeline coating(boolean shaped) {
        return lazy(shaped ? coatingShape : coating);
    }

    CompiledRenderPipeline surface(boolean shaped) {
        return lazy(shaped ? surfaceShape : surface);
    }

    CompiledRenderPipeline surfaceDepth(boolean shaped) {
        return lazy(shaped ? surfaceDepthShape : surfaceDepth);
    }

    CompiledRenderPipeline resolve() {
        return lazy(resolve);
    }

    private CompiledRenderPipeline lazy(RenderPipeline pipeline) {
        if (!prepared || closed) {
            throw new IllegalStateException("Portal pipeline bank is not prepared");
        }
        CompiledRenderPipeline result = compiled.get(pipeline);
        if (result == null) {
            result = device.compilePipeline(pipeline, sources, Util.backgroundExecutor()).join().finishCompile();
            if (result == null) {
                throw new IllegalStateException("Could not compile portal pipeline " + pipeline.getLocation());
            }
            compiled.put(pipeline, result);
        }
        return result;
    }

    /**
     * The cache the game's feature pipelines draw from inside a view, or null when the game's own cache serves: the
     * features of a reflected view draw both faces, and every feature drawn into a target of another colour format
     * needs a copy declared for it.
     */
    PipelineCache features(boolean reflected) {
        if (!prepared || closed) {
            throw new IllegalStateException("Portal pipeline bank is not prepared");
        }
        if (!reflected && colorFormat == ColorTargetState.DEFAULT.format()) {
            return null;
        }
        if (reflected) {
            if (reflectedFeatures == null) {
                reflectedFeatures = new DerivedCache(true, colorFormat);
            }
            return reflectedFeatures;
        }
        if (features == null) {
            features = new DerivedCache(false, colorFormat);
        }
        return features;
    }

    static ColorTargetState target(ColorTargetState state, GpuFormat colorFormat) {
        return state.format() == colorFormat ? state : new ColorTargetState(state.blendFunction(), colorFormat, state.writeMask());
    }

    static RenderPipeline terrain(String name, RenderPipeline original, boolean rgss, VertexFormat format) {
        return terrain(name, original, rgss, format, ColorTargetState.DEFAULT.format());
    }

    static RenderPipeline terrain(String name, RenderPipeline original, boolean rgss, VertexFormat format, GpuFormat colorFormat) {
        RenderPipeline.Builder builder = RenderPipeline.builder().withLocation(Identifier.fromNamespaceAndPath("wormholes", "portal_" + name + (rgss ? "_rgss" : "")))
            .withVertexShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_block")).withFragmentShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_block"))
            .withDepthStencilState(original.getDepthStencilState()).withCull(!name.endsWith("_reflected") && original.isCull())
            .withVertexBinding(0, format).withPrimitiveTopology(PrimitiveTopology.QUADS)
            .withColorTargetState(target(original.getColorTargetStates().getFirst(), colorFormat)).withBindGroupLayout(PORTAL);
        for (BindGroupLayout layout : original.getBindGroupLayouts()) {
            builder.withBindGroupLayout(layout);
        }
        builder.withPushConstantSize(SECTION_OFFSET_BYTES).withShaderDefine("PORTAL_SHADOW")
            .withBindGroupLayout(BindGroupLayout.builder().withUniform("PortalShadow", UniformType.COMBINED_IMAGE_SAMPLER).build());
        if (name.startsWith("cutout")) {
            builder.withShaderDefine("ALPHA_CUTOUT", Float.parseFloat(RenderPipelines.CUTOUT_BLOCK.getShaderDefines().values().get("ALPHA_CUTOUT")));
        }
        if (rgss) {
            builder.withShaderDefine("USE_RGSS");
        }
        return builder.build();
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        prepared = false;
        RuntimeException failure = null;
        for (CompiledRenderPipeline pipeline : compiled.values()) {
            try {
                pipeline.close();
            } catch (RuntimeException closeFailure) {
                failure = collectFailure(failure, closeFailure);
            }
        }
        compiled.clear();
        if (reflectedFeatures != null) {
            try {
                reflectedFeatures.close();
            } catch (RuntimeException closeFailure) {
                failure = collectFailure(failure, closeFailure);
            }
            reflectedFeatures = null;
        }
        if (features != null) {
            try {
                features.close();
            } catch (RuntimeException closeFailure) {
                failure = collectFailure(failure, closeFailure);
            }
            features = null;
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

    private static void createTerrain(EnumMap<ChunkSectionLayer, RenderPipeline> terrain,
                                      EnumMap<ChunkSectionLayer, RenderPipeline> reflectedTerrain, boolean rgss, GpuFormat colorFormat) {
        terrain.put(ChunkSectionLayer.SOLID, terrain("solid", RenderPipelines.SOLID_BLOCK, rgss, DefaultVertexFormat.BLOCK, colorFormat));
        terrain.put(ChunkSectionLayer.CUTOUT, terrain("cutout", RenderPipelines.CUTOUT_BLOCK, rgss, DefaultVertexFormat.BLOCK, colorFormat));
        terrain.put(ChunkSectionLayer.TRANSLUCENT, terrain("translucent", RenderPipelines.TRANSLUCENT_BLOCK, rgss, DefaultVertexFormat.BLOCK, colorFormat));
        reflectedTerrain.put(ChunkSectionLayer.SOLID, terrain("solid_reflected", RenderPipelines.SOLID_BLOCK, rgss, DefaultVertexFormat.BLOCK, colorFormat));
        reflectedTerrain.put(ChunkSectionLayer.CUTOUT, terrain("cutout_reflected", RenderPipelines.CUTOUT_BLOCK, rgss, DefaultVertexFormat.BLOCK, colorFormat));
        reflectedTerrain.put(ChunkSectionLayer.TRANSLUCENT, terrain("translucent_reflected", RenderPipelines.TRANSLUCENT_BLOCK, rgss, DefaultVertexFormat.BLOCK, colorFormat));
    }

    private CompiledRenderPipeline compiled(RenderPipeline pipeline) {
        if (!prepared || closed) {
            throw new IllegalStateException("Portal pipeline bank is not prepared");
        }
        return Objects.requireNonNull(compiled.get(pipeline));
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

    /** The game's feature pipelines as copies for a view: culling off when the view is reflected, colour targets in the view's format. */
    private static final class DerivedCache extends PipelineCache {
        private final Map<RenderPipeline, RenderPipeline> variants = new HashMap<>();
        private final boolean reflected;
        private final GpuFormat colorFormat;

        private DerivedCache(boolean reflected, GpuFormat colorFormat) {
            super(RenderSystem.getDevice(), new Sources(Minecraft.getInstance().getResourceManager()));
            this.reflected = reflected;
            this.colorFormat = colorFormat;
        }

        @Override
        public CompiledRenderPipeline get(RenderPipeline pipeline) {
            return super.get(variants.computeIfAbsent(pipeline, source -> new DerivedPipeline(source, reflected, colorFormat)));
        }
    }

    private static final class DerivedPipeline extends RenderPipeline {
        private DerivedPipeline(RenderPipeline source, boolean reflected, GpuFormat colorFormat) {
            super(source.getLocation().withSuffix(reflected ? "_wormholes_reflected" : "_wormholes_view"), source.getShaders(), source.getShaderDefines(),
                source.getBindGroupLayouts(), source.getColorTargetStates().stream().map(state -> target(state, colorFormat)).toArray(ColorTargetState[]::new),
                source.getDepthStencilState(), source.getPolygonMode(), !reflected && source.isCull(), source.getVertexFormatBindings().toArray(VertexFormat[]::new),
                source.getPrimitiveTopology(), source.pushConstantSize(), source.getSortKey());
        }
    }

    private static final class Sources implements ShaderSource {
        private final ResourceManager resources;
        private final Map<Identifier, CachedIncludeSource> includes;
        private final Map<String, String> shaders = new HashMap<>();

        private Sources(ResourceManager resources) {
            this.resources = resources;
            includes = ShaderManager.listAllIncludes(resources);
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
