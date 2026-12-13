package art.arcane.wormholes.modded.client.render;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompareOp;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
import com.mojang.renderpearl.api.pipeline.UniformType;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.pipeline.variant.BlockRenderPipelineVariant;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * The pipelines of the merged streamed path. With {@code instanced} every sub-draw of a multi-draw finds its row or
 * sub-draw index in its instance index; without it a run of sub-draws is one draw whose vertices pull their sub-draw,
 * index and attributes from the arenas and the pull table.
 */
final class MergedPipelines implements AutoCloseable {
    static final GpuFormat OWNER_FORMAT = GpuFormat.R32_FLOAT;
    static final int DRAW_CONSTANT_BYTES = 16;
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final BindGroupLayout TABLES = BindGroupLayout.builder()
        .withUniform(MergedTables.FRAME, UniformType.COMBINED_IMAGE_SAMPLER).build();
    private static final BindGroupLayout PULLS = BindGroupLayout.builder()
        .withUniform(MergedTables.PULLS, UniformType.TEXEL_BUFFER, MergedTables.PULL_FORMAT)
        .withUniform(MergedTables.SHORT_INDICES, UniformType.TEXEL_BUFFER, GpuFormat.R16_UINT)
        .withUniform(MergedTables.INT_INDICES, UniformType.TEXEL_BUFFER, GpuFormat.R32_UINT)
        .withUniform(MergedTables.VERTICES, UniformType.TEXEL_BUFFER, GpuFormat.R32_UINT).build();
    private static final BindGroupLayout COLORS = BindGroupLayout.builder()
        .withUniform(MergedTables.COLORS, UniformType.TEXEL_BUFFER, GpuFormat.RGBA8_UNORM).build();

    private final GpuFormat colorFormat;
    private final boolean instanced;
    private final RenderPipeline ownerRoot;
    private final RenderPipeline ownerRootShaped;
    private final RenderPipeline ownerNested;
    private final RenderPipeline ownerNestedShaped;
    private final RenderPipeline fill;
    private final RenderPipeline child;
    private final RenderPipeline root;
    private final RenderPipeline rootFeather;
    private final RenderPipeline nestedFeather;
    private final RenderPipeline[] coating = new RenderPipeline[4];
    private final RenderPipeline lightmap;
    private final RenderPipeline confine;
    private final RenderPipeline restore;
    private final Map<ChunkSectionLayer, RenderPipeline[]> terrain = new EnumMap<>(ChunkSectionLayer.class);
    private final Map<RenderPipeline, RenderPassLayout.Subpass> subpasses = new IdentityHashMap<>();
    private final PortalPipelines.Programs compiled;
    private boolean prepared;
    private boolean failed;

    MergedPipelines(GpuFormat colorFormat, boolean instanced) {
        this.colorFormat = colorFormat;
        this.instanced = instanced;
        RenderPassLayout.Subpass owner = PortalPasses.layout(OWNER_FORMAT, GpuFormat.D32_FLOAT).subpass(0);
        RenderPassLayout.Subpass view = PortalPasses.layout(colorFormat, GpuFormat.D32_FLOAT).subpass(0);
        ownerRoot = add(owner(false, false), owner);
        ownerRootShaped = add(owner(true, false), owner);
        ownerNested = add(owner(false, true), owner);
        ownerNestedShaped = add(owner(true, true), owner);
        fill = add(screen("portal_merged_fill", "core/portal_merged_fill", BindGroupLayout.builder()
            .withUniform("Owner", UniformType.COMBINED_IMAGE_SAMPLER).withUniform("SkyLayer", UniformType.COMBINED_IMAGE_SAMPLER).build(),
            new DepthStencilState(CompareOp.ALWAYS_PASS, false), true, true), view);
        child = add(screen("portal_merged_child", "core/portal_merged_child", BindGroupLayout.builder()
            .withUniform("Owner", UniformType.COMBINED_IMAGE_SAMPLER).withUniform("LevelColor", UniformType.COMBINED_IMAGE_SAMPLER).build(),
            new DepthStencilState(CompareOp.ALWAYS_PASS, false), false, false), view);
        root = add(screen("portal_merged_root", "core/portal_merged_root", BindGroupLayout.builder()
            .withUniform("Owner", UniformType.COMBINED_IMAGE_SAMPLER).withUniform("LevelColor", UniformType.COMBINED_IMAGE_SAMPLER)
            .withUniform("LevelDepth", UniformType.COMBINED_IMAGE_SAMPLER).build(),
            new DepthStencilState(CompareOp.ALWAYS_PASS, true), true, false), view);
        confine = add(confine(false), view);
        restore = add(confine(true), view);
        rootFeather = add(feather(true), view);
        nestedFeather = add(feather(false), view);
        for (int variant = 0; variant < coating.length; variant++) {
            coating[variant] = coating((variant & 1) != 0, (variant & 2) != 0);
        }
        lightmap = add(RenderPipeline.builder().withLocation(Identifier.fromNamespaceAndPath("wormholes", "portal_merged_lightmap"))
            .withVertexShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_merged_screen"))
            .withFragmentShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_merged_lightmap"))
            .withBindGroupLayout(TABLES)
            .withColorTargetState(ColorTargetState.DEFAULT).withCull(false)
            .withVertexBinding(0, DefaultVertexFormat.POSITION).withPrimitiveTopology(PrimitiveTopology.QUADS).build(),
            PortalPasses.layout(GpuFormat.RGBA8_UNORM, null).subpass(0));
        RenderPipeline solid = PortalPipelines.block(BlockRenderPipelineVariant.SOLID);
        RenderPipeline cutout = PortalPipelines.block(BlockRenderPipelineVariant.CUTOUT);
        RenderPipeline translucent = PortalPipelines.block(BlockRenderPipelineVariant.TRANSLUCENT);
        terrain.put(ChunkSectionLayer.SOLID, terrainBank("solid", solid, view));
        terrain.put(ChunkSectionLayer.CUTOUT, terrainBank("cutout", cutout, view));
        terrain.put(ChunkSectionLayer.TRANSLUCENT, terrainBank("translucent", translucent, view));
        compiled = new PortalPipelines.Programs(UnaryOperator.identity());
    }

    GpuFormat colorFormat() {
        return colorFormat;
    }

    boolean instanced() {
        return instanced;
    }

    /** Compiles every merged pipeline once; false when one does not compile here, in which case frames keep another path. */
    boolean prepare() {
        RenderSystem.assertOnRenderThread();
        if (prepared || failed) {
            return prepared;
        }
        try {
            for (Map.Entry<RenderPipeline, RenderPassLayout.Subpass> entry : subpasses.entrySet()) {
                if (compiled.get(entry.getKey(), entry.getValue()) == null) {
                    throw new IllegalStateException("Could not compile portal pipeline " + entry.getKey().getLocation());
                }
            }
            prepared = true;
        } catch (RuntimeException failure) {
            failed = true;
            LOGGER.warn("Merged streamed view pipelines did not compile; streamed views use another path", failure);
        }
        return prepared;
    }

    CompiledRenderPipeline owner(boolean shaped, boolean nested, RenderPass pass) {
        return compiled(nested ? shaped ? ownerNestedShaped : ownerNested : shaped ? ownerRootShaped : ownerRoot, pass);
    }

    CompiledRenderPipeline fill(RenderPass pass) {
        return compiled(fill, pass);
    }

    CompiledRenderPipeline child(RenderPass pass) {
        return compiled(child, pass);
    }

    CompiledRenderPipeline root(RenderPass pass) {
        return compiled(root, pass);
    }

    CompiledRenderPipeline feather(boolean rootLevel, RenderPass pass) {
        return compiled(rootLevel ? rootFeather : nestedFeather, pass);
    }

    /** Compiled on first use, so frames without a coated mirror never build it. */
    CompiledRenderPipeline coating(boolean shaped, boolean rootLevel, RenderPass pass) {
        return compiled(coating[(shaped ? 1 : 0) + (rootLevel ? 2 : 0)], pass);
    }

    /**
     * Gives every pixel but one row's the nearest depth, so that row's features draw only over its own pixels; with
     * {@code restore} puts back the depth those pixels had.
     */
    CompiledRenderPipeline confine(boolean restore, RenderPass pass) {
        return compiled(restore ? this.restore : confine, pass);
    }

    CompiledRenderPipeline lightmap(RenderPass pass) {
        return compiled(lightmap, pass);
    }

    CompiledRenderPipeline terrain(ChunkSectionLayer layer, boolean reflected, boolean rgss, RenderPass pass) {
        return compiled(terrain.get(layer)[(reflected ? 2 : 0) + (rgss ? 1 : 0)], pass);
    }

    @Override
    public void close() {
        prepared = false;
        compiled.close();
    }

    private RenderPipeline add(RenderPipeline pipeline, RenderPassLayout.Subpass subpass) {
        subpasses.put(pipeline, subpass);
        return pipeline;
    }

    private CompiledRenderPipeline compiled(RenderPipeline pipeline, RenderPass pass) {
        if (!prepared) {
            throw new IllegalStateException("Merged portal pipelines are not prepared");
        }
        CompiledRenderPipeline result = compiled.get(pipeline, pass.activeSubpass());
        if (result == null) {
            throw new IllegalStateException("Could not compile portal pipeline " + pipeline.getLocation());
        }
        return result;
    }

    /** Vertex input of a pipeline drawing meshes of {@code format}: bound vertex buffers, or vertices pulled from the arenas. */
    private RenderPipeline.Builder drawn(RenderPipeline.Builder builder, VertexFormat format, PrimitiveTopology topology, boolean colors) {
        if (instanced) {
            return builder.withVertexBinding(0, format).withPrimitiveTopology(topology);
        }
        builder.withShaderDefine("PULL_VERTICES").withBindGroupLayout(PULLS).withPushConstantSize(DRAW_CONSTANT_BYTES)
            .withPrimitiveTopology(PrimitiveTopology.TRIANGLES);
        if (colors) {
            builder.withBindGroupLayout(COLORS);
        }
        return builder;
    }

    private RenderPipeline owner(boolean shaped, boolean nested) {
        RenderPipeline.Builder builder = RenderPipeline.builder()
            .withLocation(Identifier.fromNamespaceAndPath("wormholes", "portal_merged_owner" + (shaped ? "_shaped" : "") + (nested ? "_nested" : "")))
            .withVertexShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_merged_owner"))
            .withFragmentShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_merged_owner"))
            .withBindGroupLayout(TABLES)
            .withDepthStencilState(DepthStencilState.DEFAULT).withColorTargetState(ColorTargetState.DEFAULT).withCull(false);
        if (shaped) {
            builder.withShaderDefine("PORTAL_SHAPE");
        }
        if (nested) {
            builder.withShaderDefine("PARENT_OWNER");
            builder.withBindGroupLayout(BindGroupLayout.builder().withUniform("ParentOwner", UniformType.COMBINED_IMAGE_SAMPLER).build());
        }
        return drawn(builder, shaped ? DefaultVertexFormat.POSITION_TEX : DefaultVertexFormat.POSITION,
            shaped ? PrimitiveTopology.TRIANGLES : PrimitiveTopology.QUADS, false).build();
    }

    private static RenderPipeline confine(boolean restore) {
        BindGroupLayout.Builder samplers = BindGroupLayout.builder().withUniform("Owner", UniformType.COMBINED_IMAGE_SAMPLER);
        RenderPipeline.Builder builder = RenderPipeline.builder()
            .withLocation(Identifier.fromNamespaceAndPath("wormholes", restore ? "portal_merged_restore" : "portal_merged_confine"))
            .withVertexShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_merged_screen"))
            .withFragmentShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_merged_confine"))
            .withDepthStencilState(new DepthStencilState(CompareOp.ALWAYS_PASS, true))
            .withColorTargetState(new ColorTargetState(Optional.empty(), ColorTargetState.WRITE_NONE)).withCull(false)
            .withVertexBinding(0, DefaultVertexFormat.POSITION).withPrimitiveTopology(PrimitiveTopology.QUADS)
            .withPushConstantSize(DRAW_CONSTANT_BYTES);
        if (restore) {
            builder.withShaderDefine("RESTORE");
            samplers.withUniform("Kept", UniformType.COMBINED_IMAGE_SAMPLER);
        }
        return builder.withBindGroupLayout(samplers.build()).build();
    }

    private RenderPipeline feather(boolean rootLevel) {
        RenderPipeline.Builder builder = RenderPipeline.builder()
            .withLocation(Identifier.fromNamespaceAndPath("wormholes", rootLevel ? "portal_merged_feather_root" : "portal_merged_feather"))
            .withVertexShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_merged_owner"))
            .withFragmentShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_merged_feather"))
            .withShaderDefine("PORTAL_SHAPE")
            .withBindGroupLayout(TABLES)
            .withBindGroupLayout(BindGroupLayout.builder().withUniform(rootLevel ? "LayerDepth" : "Owner", UniformType.COMBINED_IMAGE_SAMPLER).build())
            .withDepthStencilState(rootLevel ? new DepthStencilState(CompareOp.ALWAYS_PASS, false) : new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false))
            .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT)).withCull(false);
        if (rootLevel) {
            builder.withShaderDefine("ROOT_FEATHER");
        }
        return drawn(builder, DefaultVertexFormat.POSITION_TEX, PrimitiveTopology.TRIANGLES, false).build();
    }

    private RenderPipeline coating(boolean shaped, boolean rootLevel) {
        RenderPipeline.Builder builder = RenderPipeline.builder()
            .withLocation(Identifier.fromNamespaceAndPath("wormholes", "portal_merged_coating" + (shaped ? "_shaped" : "") + (rootLevel ? "_root" : "")))
            .withVertexShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_merged_owner"))
            .withFragmentShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_merged_coating"))
            .withShaderDefine("PORTAL_COATING")
            .withBindGroupLayout(TABLES)
            .withBindGroupLayout(BindGroupLayout.builder().withUniform(rootLevel ? "LayerDepth" : "Owner", UniformType.COMBINED_IMAGE_SAMPLER).build())
            .withBindGroupLayout(BindGroupLayout.builder().withUniform("Coating", UniformType.UNIFORM_BUFFER).build())
            .withDepthStencilState(rootLevel ? new DepthStencilState(CompareOp.ALWAYS_PASS, false) : new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false))
            .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT)).withCull(false);
        if (shaped) {
            builder.withShaderDefine("PORTAL_SHAPE");
        }
        if (rootLevel) {
            builder.withShaderDefine("ROOT_COATING");
        }
        return drawn(builder, shaped ? DefaultVertexFormat.POSITION_TEX : DefaultVertexFormat.POSITION,
            shaped ? PrimitiveTopology.TRIANGLES : PrimitiveTopology.QUADS, false).build();
    }

    private static RenderPipeline screen(String name, String fragment, BindGroupLayout samplers, DepthStencilState depth, boolean tables,
                                         boolean constant) {
        RenderPipeline.Builder builder = RenderPipeline.builder().withLocation(Identifier.fromNamespaceAndPath("wormholes", name))
            .withVertexShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_merged_screen"))
            .withFragmentShader(Identifier.fromNamespaceAndPath("wormholes", fragment));
        if (tables) {
            builder.withBindGroupLayout(TABLES);
        }
        builder.withBindGroupLayout(samplers)
            .withDepthStencilState(depth).withColorTargetState(ColorTargetState.DEFAULT).withCull(false)
            .withVertexBinding(0, DefaultVertexFormat.POSITION).withPrimitiveTopology(PrimitiveTopology.QUADS);
        if (constant) {
            builder.withPushConstantSize(DRAW_CONSTANT_BYTES);
        }
        return builder.build();
    }

    /** Normal, normal RGSS, reflected and reflected RGSS terrain of one layer. */
    private RenderPipeline[] terrainBank(String name, RenderPipeline original, RenderPassLayout.Subpass view) {
        List<RenderPipeline> bank = new ArrayList<>(4);
        for (boolean reflected : new boolean[] {false, true}) {
            for (boolean rgss : new boolean[] {false, true}) {
                bank.add(add(terrain(name, original, reflected, rgss, DefaultVertexFormat.BLOCK), view));
            }
        }
        return bank.toArray(RenderPipeline[]::new);
    }

    private RenderPipeline terrain(String name, RenderPipeline original, boolean reflected, boolean rgss, VertexFormat format) {
        RenderPipeline.Builder builder = RenderPipeline.builder()
            .withLocation(Identifier.fromNamespaceAndPath("wormholes", "portal_merged_" + name + (reflected ? "_reflected" : "") + (rgss ? "_rgss" : "")))
            .withVertexShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_merged_block"))
            .withFragmentShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_merged_block"))
            .withDepthStencilState(original.getDepthStencilState()).withCull(!reflected && original.isCull())
            .withColorTargetState(original.getColorTargetStates().getFirst())
            .withBindGroupLayout(TABLES)
            .withBindGroupLayout(BindGroupLayout.builder().withUniform("Sampler0", UniformType.COMBINED_IMAGE_SAMPLER)
                .withUniform("LightmapAtlas", UniformType.COMBINED_IMAGE_SAMPLER)
                .withUniform("Owner", UniformType.COMBINED_IMAGE_SAMPLER).build());
        if (name.startsWith("cutout")) {
            builder.withShaderDefine("ALPHA_CUTOUT", BlockRenderPipelineVariant.CUTOUT.alphaCutoutThreshold());
        }
        if (rgss) {
            builder.withShaderDefine("USE_RGSS");
        }
        return drawn(builder, format, PrimitiveTopology.QUADS, true).build();
    }
}
