package art.arcane.wormholes.modded.client.render;

import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.wormholes.modded.client.WormholesClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.level.BlockOutlineRenderState;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;

/** Feed the same destination geometry to the native level and the streamed feature pass. */
public record PortalHighlight(BlockOutlineRenderState outline, BlockState state, BlockStateModel model, int stage) {
    public static PortalHighlight forSurface(ApertureDescriptor surface) {
        var client = WormholesClient.instance();
        if (client == null) {
            return null;
        }
        var target = client.seamlessTravel().interaction().highlight(surface);
        if (target == null) {
            return null;
        }
        var game = Minecraft.getInstance();
        var pos = target.pos();
        BlockState state = target.world().getBlockState(pos);
        if (state.isAir()) {
            return null;
        }
        var model = game.getModelManager().getBlockStateModelSet().get(state);
        var shape = state.getShape(target.world(), pos, CollisionContext.of(game.player));
        var outline = new BlockOutlineRenderState(pos, model.hasMaterialFlag(1), game.options.highContrastBlockOutline().get(), shape);
        return new PortalHighlight(outline, state, model, target.stage());
    }

    public void submit(LevelRenderState level, SubmitNodeCollector collector) {
        var eye = level.cameraRenderState.pos;
        var pos = outline.pos();
        var pose = new PoseStack();
        // Move the overlay toward the eye along each view ray. This preserves the silhouette
        // while separating it from the terrain depth in the shared stencil target.
        pose.scale(0.999F, 0.999F, 0.999F);
        pose.translate(pos.getX() - eye.x, pos.getY() - eye.y, pos.getZ() - eye.z);
        PortalHighlightDraw.submit(this, pose, collector);
    }
}
