package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.optics.frame.Similarity;
import art.arcane.optics.gravity.GravityRuntime;
import art.arcane.optics.gravity.client.GravityRenderTransform;
import art.arcane.optics.math.Face;
import art.arcane.optics.math.Vec3d;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

import java.util.List;

/** An entity in an opening is in one level but seen from both. This adds its other half as a copy. */
final class StraddlingEntities {
    private static final double POSITION_EPSILON_SQUARED = 1.0E-10D;

    private StraddlingEntities() {
    }

    /** Adds the entities of {@code source} that reach through the opening of {@code view} into its destination. */
    static void inner(PortalView view, LevelRenderState state, ClientLevel source, float partialTicks) {
        copy(source, view.surface(), view.toDestination(), state, partialTicks);
    }

    /** Adds the entities that reach out of the openings of {@code level} from the levels behind them. */
    static void outer(List<PortalView> views, ClientLevel level, LevelRenderState state, float partialTicks) {
        for (PortalView view : views) {
            if (view.source() == level) {
                copy(view.destination(), view.exit(), view.toDestination().inverse(), state, partialTicks);
            }
        }
    }

    private static void copy(ClientLevel level, PortalSurface surface, Similarity transform, LevelRenderState state, float partialTicks) {
        if (surface.geometry().mirror() || ViewTransforms.reflects(transform)) {
            return;
        }
        EntityRenderDispatcher dispatcher = Minecraft.getInstance().getEntityRenderDispatcher();
        for (Entity entity : StraddleSearch.find(level, surface)) {
            if (StraddleSearch.hidden(entity, transform, state.cameraRenderState.pos, partialTicks)) {
                continue;
            }
            EntityRenderState copy = dispatcher.extractEntity(entity, partialTicks);
            Vec3d position = transform.point(new Vec3d(copy.x, copy.y, copy.z));
            if (entity == Minecraft.getInstance().player && playerAlreadyVisible(state.entityRenderStates, entity.getId(), position)
                || !transform(copy, transform)) {
                continue;
            }
            copy.x = position.x();
            copy.y = position.y();
            copy.z = position.z();
            copy.leashStates = null;
            state.entityRenderStates.add(copy);
        }
    }

    /** Turns and scales an extracted entity. False when it cannot be shown that way. */
    static boolean transform(EntityRenderState copy, Similarity transform) {
        if (transform.rigid().reflects()) {
            return false;
        }
        boolean upright = transform.isRigid() && transform.rigid().permutation().face(Face.U) == Face.U;
        if (copy instanceof LivingEntityRenderState living) {
            Quaternionf model = (Quaternionf) GravityRuntime.modelRotation(copy);
            Quaternionf portal = GravityRenderTransform.rotation(transform.rigid().permutation());
            GravityRuntime.modelRotation(copy, model == null ? portal : portal.mul(model));
            living.scale *= (float) transform.scale();
        } else if (!upright) {
            return false;
        }
        float scale = (float) transform.scale();
        copy.boundingBoxWidth *= scale;
        copy.boundingBoxHeight *= scale;
        copy.eyeHeight *= scale;
        if (!upright) {
            copy.shadowPieces.clear();
            copy.shadowRadius = 0.0F;
        }
        if (copy.nameTagAttachment != null) {
            copy.nameTagAttachment = vector(copy.nameTagAttachment, transform);
        }
        if (copy.passengerOffset != null) {
            copy.passengerOffset = vector(copy.passengerOffset, transform);
        }
        return true;
    }

    /** A crossing player can already be in the state at the place of its copy. */
    static boolean playerAlreadyVisible(List<EntityRenderState> states, int playerId, Vec3d position) {
        for (EntityRenderState state : states) {
            if (!(state instanceof AvatarRenderState avatar) || avatar.id != playerId) {
                continue;
            }
            double dx = state.x - position.x();
            double dy = state.y - position.y();
            double dz = state.z - position.z();
            if (dx * dx + dy * dy + dz * dz <= POSITION_EPSILON_SQUARED) {
                return true;
            }
        }
        return false;
    }

    private static Vec3 vector(Vec3 offset, Similarity transform) {
        Vec3d mapped = transform.vector(new Vec3d(offset.x, offset.y, offset.z));
        return new Vec3(mapped.x(), mapped.y(), mapped.z());
    }
}
