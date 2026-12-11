package art.arcane.wormholes.modded.client.render;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.renderer.RenderPassLayouts;
import org.joml.Vector4fc;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/** Render pass layouts for the attachments Wormholes draws into, so a pass and the pipelines bound in it agree on formats. */
public final class PortalPasses {
    private static final Map<List<GpuFormat>, RenderPassLayout> LAYOUTS = new ConcurrentHashMap<>();

    private PortalPasses() {
    }

    public static RenderPassLayout layout(GpuFormat color, GpuFormat depth) {
        List<GpuFormat> formats = depth == null ? List.of(color) : List.of(color, depth);
        for (RenderPassLayout known : List.of(RenderPassLayouts.COLOR_DEPTH, RenderPassLayouts.COLOR_ONLY)) {
            if (known.attachmentFormats().equals(formats)) {
                return known;
            }
        }
        return LAYOUTS.computeIfAbsent(formats, ignored -> depth == null
            ? RenderPassLayout.simple("Wormholes " + color, color)
            : RenderPassLayout.simple("Wormholes " + color + " " + depth, color, depth));
    }

    public static RenderPassLayout layout(RenderTarget target) {
        return layout(target.getColorTexture().getFormat(), target.getDepthTexture() == null ? null : target.getDepthTexture().getFormat());
    }

    public static RenderPassLayout layout(GpuTextureView color, GpuTextureView depth) {
        return layout(color.texture().getFormat(), depth == null ? null : depth.texture().getFormat());
    }

    public static RenderPass open(Supplier<String> label, RenderTarget target) {
        return open(label, target.getColorTextureView(), Optional.empty(), target.getDepthTextureView(), OptionalDouble.empty());
    }

    public static RenderPass open(Supplier<String> label, GpuTextureView color, Optional<Vector4fc> clearColor, GpuTextureView depth,
                                  OptionalDouble clearDepth) {
        if (depth == null) {
            return PortalFrameStats.instance().opened(RenderSystem.getDevice().createCommandEncoder().createRenderPass(label, layout(color, null), color, clearColor));
        }
        return PortalFrameStats.instance().opened(RenderSystem.getDevice().createCommandEncoder().createRenderPass(label, layout(color, depth), color, clearColor, depth, clearDepth));
    }

    public static RenderPass open(Supplier<String> label, GpuTextureView color, Optional<Vector4fc> clearColor, GpuTextureView depth,
                                  OptionalDouble clearDepth, RenderPass.RenderArea area) {
        return PortalFrameStats.instance().opened(RenderSystem.getDevice().createCommandEncoder().createRenderPass(label, layout(color, depth), color, clearColor, depth, clearDepth, area));
    }

    public static CompiledRenderPipeline compiled(RenderPipeline pipeline, RenderPass pass) {
        return RenderSystem.getCompiledPipeline(pipeline, pass.activeSubpass());
    }
}
