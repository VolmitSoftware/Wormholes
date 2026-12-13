package art.arcane.wormholes.modded.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.world.level.block.RenderShape;

final class PortalHighlightDraw {
    private PortalHighlightDraw() {}

    static void submit(PortalHighlight highlight, PoseStack pose, SubmitNodeCollector collector) {
        var outline = highlight.outline();
        var state = highlight.state();
        var model = highlight.model();
        collector.submitCustomGeometry(pose, RenderTypes.lines(), (transform, vertices) -> {
            var stack = new PoseStack();
            stack.last().set(transform);
            net.minecraft.client.renderer.ShapeRenderer.renderShape(stack, vertices, outline.shape(), 0, 0, 0, 0x66000000, 2);
        });
        if (highlight.stage() >= 0 && state.getRenderShape() == RenderShape.MODEL) {
            pose.translate(state.getOffset(outline.pos()));
            collector.submitBreakingBlockModel(pose, model, state.getSeed(outline.pos()), highlight.stage());
        }
    }
}
