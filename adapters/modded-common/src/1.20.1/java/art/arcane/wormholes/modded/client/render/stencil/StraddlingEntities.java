package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.optics.frame.Similarity;
import art.arcane.optics.math.Vec3d;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

import java.util.List;

/** An entity in an opening is in one level but seen from both. This draws its other half. */
final class StraddlingEntities {
    private StraddlingEntities() {
    }

    /** Draws the entities that reach through the opening of the open {@code view} into its destination. */
    static void inner(PortalView view, Vec3 camera, PoseStack pose, MultiBufferSource.BufferSource buffers, float partialTicks) {
        draw(view.source(), view.surface(), view.toDestination(), camera, pose, buffers, partialTicks);
    }

    /** Draws the entities that reach out of the openings of {@code level} from the levels behind them. */
    static void outer(List<PortalView> views, ClientLevel level, Vec3 camera, PoseStack pose, MultiBufferSource.BufferSource buffers,
                      float partialTicks) {
        for (PortalView view : views) {
            if (view.source() == level) {
                draw(view.destination(), view.exit(), view.toDestination().inverse(), camera, pose, buffers, partialTicks);
            }
        }
    }

    private static void draw(ClientLevel level, PortalSurface surface, Similarity transform, Vec3 camera, PoseStack pose,
                             MultiBufferSource.BufferSource buffers, float partialTicks) {
        if (surface.geometry().mirror() || ViewTransforms.reflects(transform)) {
            return;
        }
        List<Entity> entities = StraddleSearch.find(level, surface);
        if (entities.isEmpty()) {
            return;
        }
        EntityRenderDispatcher dispatcher = Minecraft.getInstance().getEntityRenderDispatcher();
        Quaternionf turn = ViewTransforms.rotation(transform.rigid().permutation()).getNormalizedRotation(new Quaternionf());
        float scale = (float) transform.scale();
        // A shadow would fall on the blocks around the original.
        dispatcher.setRenderShadow(false);
        try {
            for (Entity entity : entities) {
                if (StraddleSearch.hidden(entity, transform, camera, partialTicks)) {
                    continue;
                }
                Vec3 origin = entity.getPosition(partialTicks);
                Vec3d position = transform.point(new Vec3d(origin.x, origin.y, origin.z));
                pose.pushPose();
                try {
                    pose.translate(position.x() - camera.x, position.y() - camera.y, position.z() - camera.z);
                    pose.mulPose(turn);
                    pose.scale(scale, scale, scale);
                    dispatcher.render(entity, 0.0D, 0.0D, 0.0D, Mth.lerp(partialTicks, entity.yRotO, entity.getYRot()), partialTicks, pose,
                        buffers, dispatcher.getPackedLightCoords(entity, partialTicks));
                } finally {
                    pose.popPose();
                }
            }
            buffers.endBatch();
        } finally {
            dispatcher.setRenderShadow(true);
        }
    }
}
