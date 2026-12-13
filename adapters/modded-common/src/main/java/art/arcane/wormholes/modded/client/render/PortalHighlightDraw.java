package art.arcane.wormholes.modded.client.render;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.util.RandomSource;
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
        if (outline.highContrast()) {
            collector.submitShapeOutline(pose, outline.shape(), RenderTypes.lines(), 0xff000000, 4, outline.isTranslucent());
        }
        collector.submitShapeOutline(pose, outline.shape(), RenderTypes.lines(), outline.highContrast() ? 0xffffffff : 0x66000000,
            2, outline.isTranslucent());
        if (highlight.stage() >= 0 && state.getRenderShape() == RenderShape.MODEL) {
            var parts = new ArrayList<BlockStateModelPart>();
            model.collectParts(RandomSource.create(state.getSeed(outline.pos())), parts);
            pose.translate(state.getOffset(outline.pos()));
            collector.submitBreakingBlockModel(pose, List.copyOf(parts), highlight.stage(), outline.isTranslucent());
        }
    }
}
