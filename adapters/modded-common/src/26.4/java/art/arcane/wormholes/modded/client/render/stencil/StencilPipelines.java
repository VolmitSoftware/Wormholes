package art.arcane.wormholes.modded.client.render.stencil;

import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompareOp;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.resources.Identifier;

import java.util.List;
import java.util.Optional;

public final class StencilPipelines {
    private static final ColorTargetState NO_COLOR = new ColorTargetState(Optional.empty(), ColorTargetState.WRITE_NONE);
    private static final DepthStencilState TESTED = new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false);
    private static final DepthStencilState WRITTEN = new DepthStencilState(CompareOp.ALWAYS_PASS, true);
    // The deferred parent keeps its own depth attachment while the child renders.
    // A passing aperture fragment can publish depth together with the stencil increment.
    private static final DepthStencilState MARK_DEPTH = new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, true);
    static final RenderPipeline HISTORY = RenderPipeline.builder()
        .withLocation(Identifier.fromNamespaceAndPath("wormholes", "pipeline/portal_stencil_history"))
        .withVertexShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_stencil_aperture"))
        .withFragmentShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_stencil_aperture"))
        .withShaderDefine("PORTAL_HISTORY")
        .withBindGroupLayout(BindGroupLayouts.PROJECTION).withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
        .withBindGroupLayout(BindGroupLayout.builder().withUniform("Sampler0", UniformType.COMBINED_IMAGE_SAMPLER).build())
        .withColorTargetState(ColorTargetState.DEFAULT).withDepthStencilState(MARK_DEPTH).withCull(false)
        .withVertexBinding(0, DefaultVertexFormat.POSITION_TEX).withPrimitiveTopology(PrimitiveTopology.QUADS).build();
    private static final RenderPipeline MARK = aperture("mark", PrimitiveTopology.QUADS, DefaultVertexFormat.POSITION, MARK_DEPTH);
    private static final RenderPipeline MARK_SHAPED = aperture("mark_shaped", PrimitiveTopology.TRIANGLES, DefaultVertexFormat.POSITION_TEX, MARK_DEPTH);
    public static final RenderPipeline MASK = aperture("mask", PrimitiveTopology.QUADS, DefaultVertexFormat.POSITION, TESTED);
    public static final RenderPipeline MASK_SHAPED = aperture("mask_shaped", PrimitiveTopology.TRIANGLES, DefaultVertexFormat.POSITION_TEX, TESTED);
    public static final RenderPipeline DEPTH = aperture("depth", PrimitiveTopology.QUADS, DefaultVertexFormat.POSITION, WRITTEN);
    public static final RenderPipeline DEPTH_SHAPED = aperture("depth_shaped", PrimitiveTopology.TRIANGLES, DefaultVertexFormat.POSITION_TEX, WRITTEN);
    public static final RenderPipeline CLAMP = fill("clamp", NO_COLOR, Optional.empty());
    public static final RenderPipeline CLEAR = fill("clear", ColorTargetState.DEFAULT, Optional.of(WRITTEN));
    public static final RenderPipeline VIEW_DEPTH = viewDepth("view_depth", PrimitiveTopology.QUADS, DefaultVertexFormat.POSITION, false, false);
    public static final RenderPipeline VIEW_DEPTH_SHAPED = viewDepth("view_depth_shaped", PrimitiveTopology.TRIANGLES, DefaultVertexFormat.POSITION_TEX, true, false);
    public static final RenderPipeline DIRECT_DEPTH = viewDepth("direct_depth", PrimitiveTopology.QUADS, DefaultVertexFormat.POSITION, false, true);
    public static final RenderPipeline DEPTH_PUBLISH = RenderPipeline.builder().withLocation(Identifier.fromNamespaceAndPath("wormholes", "pipeline/portal_depth_publish"))
        .withVertexShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_layer"))
        .withFragmentShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_depth_publish"))
        .withBindGroupLayout(BindGroupLayout.builder().withUniform("Globals", UniformType.UNIFORM_BUFFER)
            .withUniform("Sampler0", UniformType.COMBINED_IMAGE_SAMPLER).withUniform("Sampler1", UniformType.COMBINED_IMAGE_SAMPLER)
            .withUniform("Sampler2", UniformType.COMBINED_IMAGE_SAMPLER).build())
        .withColorTargetState(NO_COLOR).withDepthStencilState(WRITTEN).withCull(false)
        .withVertexBinding(0, DefaultVertexFormat.POSITION).withPrimitiveTopology(PrimitiveTopology.QUADS).build();
    public static final RenderPipeline COATING = coating("coating", PrimitiveTopology.QUADS, DefaultVertexFormat.POSITION);
    public static final RenderPipeline COATING_SHAPED = coating("coating_shaped", PrimitiveTopology.TRIANGLES, DefaultVertexFormat.POSITION_TEX);
    public static final List<RenderPipeline> ALL = List.of(MASK, MASK_SHAPED, MARK, MARK_SHAPED, DEPTH, DEPTH_SHAPED, CLAMP, CLEAR, VIEW_DEPTH, VIEW_DEPTH_SHAPED, DEPTH_PUBLISH, COATING, COATING_SHAPED);

    private StencilPipelines() {
    }

    static RenderPipeline mark(boolean shaped) {
        return shaped ? MARK_SHAPED : MARK;
    }

    public static RenderPipeline mask(boolean shaped) {
        return shaped ? MASK_SHAPED : MASK;
    }

    public static RenderPipeline depth(boolean shaped) {
        return shaped ? DEPTH_SHAPED : DEPTH;
    }

    public static RenderPipeline coating(boolean shaped) {
        return shaped ? COATING_SHAPED : COATING;
    }

    private static RenderPipeline coating(String name, PrimitiveTopology topology, VertexFormat format) {
        return RenderPipeline.builder().withLocation(Identifier.fromNamespaceAndPath("wormholes", "pipeline/portal_stencil_" + name))
            .withVertexShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_stencil_aperture"))
            .withFragmentShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_coating"))
            .withShaderDefine("PORTAL_COATING").withShaderDefine("PORTAL_STENCIL")
            .withBindGroupLayout(BindGroupLayouts.PROJECTION).withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
            .withBindGroupLayout(BindGroupLayout.builder().withUniform("Coating", UniformType.UNIFORM_BUFFER).build())
            .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT)).withDepthStencilState(Optional.empty()).withCull(false)
            .withVertexBinding(0, format).withPrimitiveTopology(topology).build();
    }

    private static RenderPipeline aperture(String name, PrimitiveTopology topology, VertexFormat format, DepthStencilState depth) {
        return RenderPipeline.builder().withLocation(Identifier.fromNamespaceAndPath("wormholes", "pipeline/portal_stencil_" + name))
            .withVertexShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_stencil_aperture"))
            .withFragmentShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_stencil_aperture"))
            .withBindGroupLayout(BindGroupLayouts.PROJECTION).withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
            .withColorTargetState(NO_COLOR).withDepthStencilState(depth).withCull(false)
            .withVertexBinding(0, format).withPrimitiveTopology(topology).build();
    }

    private static RenderPipeline viewDepth(String name, PrimitiveTopology topology, VertexFormat format, boolean shaped, boolean direct) {
        RenderPipeline.Builder builder = RenderPipeline.builder().withLocation(Identifier.fromNamespaceAndPath("wormholes", "pipeline/portal_" + name))
            .withVertexShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_composite"))
            .withFragmentShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_view_depth"))
            .withBindGroupLayout(BindGroupLayout.builder().withUniform("Projection", UniformType.UNIFORM_BUFFER)
                .withUniform("DynamicTransforms", UniformType.UNIFORM_BUFFER)
                .withUniform("Sampler0", UniformType.COMBINED_IMAGE_SAMPLER).build())
            .withBindGroupLayout(BindGroupLayout.builder().withUniform("Portal", UniformType.UNIFORM_BUFFER).build())
            .withBindGroupLayout(direct
                ? BindGroupLayout.builder().withUniform("Sampler1", UniformType.COMBINED_IMAGE_SAMPLER).build()
                : BindGroupLayout.builder().withUniform("ViewDepth", UniformType.UNIFORM_BUFFER).build())
            .withColorTargetState(NO_COLOR).withDepthStencilState(WRITTEN).withCull(false)
            .withVertexBinding(0, format).withPrimitiveTopology(topology);
        if (direct) {
            builder.withShaderDefine("DIRECT_DEPTH");
        }
        if (shaped) {
            builder.withShaderDefine("PORTAL_SHAPE");
        }
        return builder.build();
    }

    private static RenderPipeline fill(String name, ColorTargetState color, Optional<DepthStencilState> depth) {
        return RenderPipeline.builder().withLocation(Identifier.fromNamespaceAndPath("wormholes", "pipeline/portal_stencil_" + name))
            .withVertexShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_stencil_fill"))
            .withFragmentShader(Identifier.fromNamespaceAndPath("wormholes", "core/portal_stencil_fill"))
            .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
            .withColorTargetState(color).withDepthStencilState(depth).withCull(false)
            .withPrimitiveTopology(PrimitiveTopology.TRIANGLES).build();
    }
}
