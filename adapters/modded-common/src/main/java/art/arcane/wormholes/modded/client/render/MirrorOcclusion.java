package art.arcane.wormholes.modded.client.render;

import art.arcane.optics.math.Box;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.occlusion.ApertureOcclusion;
import art.arcane.wormholes.modded.client.ClientRenderAccess;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;

/** Reads only already loaded terrain. The chunk and position are reused within a single query. */
public final class MirrorOcclusion implements ApertureOcclusion.Opaque {
    private final ClientLevel level;
    private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
    private LevelChunk chunk;
    private int chunkX = Integer.MIN_VALUE;
    private int chunkZ;

    private MirrorOcclusion(ClientLevel level) {
        this.level = level;
    }

    static boolean hidden(PortalScene scene, Vec3d eye, AABB bounds, int depth) {
        if (depth != 0) return false;
        var geometry = scene.geometry();
        if (!geometry.mirror() || geometry.parentPortalKey() != 0) {
            return false;
        }
        ClientLevel level = scene.sourceLevel();
        if (level == null && Minecraft.getInstance() != null) {
            level = Minecraft.getInstance().level;
        }
        return hidden(level, eye, new Box(bounds.minX, bounds.maxX, bounds.minY, bounds.maxY, bounds.minZ, bounds.maxZ));
    }

    public static boolean hidden(ClientLevel level, Vec3d eye, Box bounds) {
        return level != null && level.getChunkSource() != null && ApertureOcclusion.hidden(eye, bounds, new MirrorOcclusion(level));
    }

    @Override
    public boolean fullCube(int x, int y, int z) {
        if (chunkX != (x >> 4) || chunkZ != (z >> 4)) {
            chunkX = x >> 4;
            chunkZ = z >> 4;
            chunk = level.getChunkSource().getChunkNow(chunkX, chunkZ);
        }
        if (chunk == null) return false;
        var state = chunk.getBlockState(pos.set(x, y, z));
        return ClientRenderAccess.solidRender(state, level, pos) && state.getRenderShape() == RenderShape.MODEL;
    }
}
