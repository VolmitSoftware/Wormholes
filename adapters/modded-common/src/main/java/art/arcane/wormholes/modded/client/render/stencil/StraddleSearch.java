package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.optics.frame.Similarity;
import art.arcane.optics.math.Box;
import art.arcane.optics.math.Vec3d;
import art.arcane.wormholes.modded.client.ClientMeshEntities;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/** Finds the entities that stand in an opening. */
final class StraddleSearch {
    private static final double SEARCH_BLOCKS = 2.0D;

    private StraddleSearch() {
    }

    static List<Entity> find(ClientLevel level, PortalSurface surface) {
        Box area = surface.area();
        AABB search = new AABB(area.getXa(), area.getYa(), area.getZa(), area.getXb(), area.getYb(), area.getZb()).inflate(SEARCH_BLOCKS);
        return level.getEntities((Entity) null, search, entity -> entity.isAlive() && !ClientMeshEntities.hiddenFromWorld(entity)
            && surface.straddles(box(entity.getBoundingBox())));
    }

    /** The player's own copy would fill the screen when the camera sits in its head. */
    static boolean hidden(Entity entity, Similarity transform, Vec3 camera, float partialTicks) {
        if (entity != Minecraft.getInstance().player) {
            return false;
        }
        Vec3 eye = entity.getEyePosition(partialTicks);
        Vec3d mapped = transform.point(new Vec3d(eye.x, eye.y, eye.z));
        return !SelfVisibility.detached(new Vec3(mapped.x(), mapped.y(), mapped.z()), camera);
    }

    private static Box box(AABB bounds) {
        return new Box(bounds.minX, bounds.maxX, bounds.minY, bounds.maxY, bounds.minZ, bounds.maxZ);
    }
}
