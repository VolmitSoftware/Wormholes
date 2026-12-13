package art.arcane.wormholes.clientgametest;

import art.arcane.wormholes.modded.client.ClientRenderAccess;
import art.arcane.wormholes.modded.client.render.sodium.SodiumArrivalSection;
import art.arcane.wormholes.modded.client.render.sodium.SodiumPortalRenderer;
import art.arcane.wormholes.modded.client.render.sodium.SodiumPortalSections;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSection;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.caffeinemc.mods.sodium.client.render.chunk.map.ChunkTrackerHolder;
import net.caffeinemc.mods.sodium.client.render.chunk.storage.SectionStorage;
import net.caffeinemc.mods.sodium.client.util.FogParameters;
import net.caffeinemc.mods.sodium.client.util.GameRendererStorage;
import net.caffeinemc.mods.sodium.client.world.LevelRendererExtension;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import it.unimi.dsi.fastutil.longs.LongCollection;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.joml.Matrix4f;
import org.joml.Vector4f;

/**
 * Counts the holes a frame shows in Sodium's main terrain. Rays on a grid across the screen are cast through the client
 * level up to the distance Sodium searches before fog hides terrain, stopping at fluids as they are drawn. A ray whose
 * first block lies in a section that draws nothing, never built or dirty without a previous mesh, in a column Sodium
 * counts as ready to mesh, is a hole: that pixel shows sky or fog where terrain belongs. Columns still waiting for their
 * own or a neighbour's blocks or light are loading, not holes. A built section the server changed a block in since its
 * last build is the world changing, not a hole: its new mesh is one rebuild away, as for any block update. Render
 * thread only; Sodium only.
 */
final class ArrivalSectionProbe {
    private static final int COLUMNS = 32;
    private static final int ROWS = 18;

    private ArrivalSectionProbe() {
    }

    static int holes(Minecraft minecraft) {
        ClientLevel level = minecraft.level;
        if (level == null) {
            return 0;
        }
        RenderSectionManager sections = ((SodiumPortalRenderer) ((LevelRendererExtension) minecraft.levelRenderer).sodium$getWorldRenderer())
            .wormholes$sections();
        if (sections == null) {
            return -1;
        }
        SectionStorage storage = ((SodiumPortalSections) sections).wormholes$storage();
        LongOpenHashSet changed = settle(level, storage);
        Camera camera = ClientRenderAccess.mainCamera(minecraft);
        Vec3 eye = camera.position();
        Matrix4f inverse = camera.getViewRotationProjectionMatrix(new Matrix4f()).invert();
        FogParameters fog = ((GameRendererStorage) minecraft.gameRenderer).sodium$getFogParameters();
        double reach = Math.min((minecraft.options.getEffectiveRenderDistance() - 1) * 16.0D, ((SodiumPortalSections) sections).wormholes$searchDistance(fog));
        LongCollection ready = ChunkTrackerHolder.get(level).getReadyChunks();
        Vector4f point = new Vector4f();
        int holes = 0;
        for (int row = 0; row < ROWS; row++) {
            for (int column = 0; column < COLUMNS; column++) {
                float x = (column + 0.5F) / COLUMNS * 2.0F - 1.0F;
                float y = (row + 0.5F) / ROWS * 2.0F - 1.0F;
                inverse.transform(point.set(x, y, 1.0F, 1.0F));
                Vec3 direction = new Vec3(point.x / point.w, point.y / point.w, point.z / point.w).normalize();
                BlockHitResult hit = level.clip(new ClipContext(eye, eye.add(direction.scale(reach)), ClipContext.Block.VISUAL, ClipContext.Fluid.ANY,
                    CollisionContext.empty()));
                if (hit.getType() != HitResult.Type.BLOCK) {
                    continue;
                }
                BlockPos block = hit.getBlockPos();
                int chunkX = SectionPos.blockToSectionCoord(block.getX());
                int chunkZ = SectionPos.blockToSectionCoord(block.getZ());
                if (!ready.contains(ChunkPos.pack(chunkX, chunkZ))) {
                    continue;
                }
                long key = SectionPos.asLong(chunkX, SectionPos.blockToSectionCoord(block.getY()), chunkZ);
                RenderSection section = storage.getConsistent(key);
                if (section == null || !((SodiumArrivalSection) section).wormholes$drawable() && !(section.isBuilt() && changed.contains(key))) {
                    holes++;
                }
            }
        }
        return holes;
    }

    private static LongOpenHashSet settle(ClientLevel level, SectionStorage storage) {
        LongOpenHashSet changed = ServerBlockChanges.sections(level);
        for (LongIterator iterator = changed.iterator(); iterator.hasNext();) {
            RenderSection section = storage.getConsistent(iterator.nextLong());
            if (section == null || section.isBuilt() && section.getPendingUpdate() == 0 && !((SodiumArrivalSection) section).wormholes$buildsPending()) {
                iterator.remove();
            }
        }
        return changed;
    }
}
