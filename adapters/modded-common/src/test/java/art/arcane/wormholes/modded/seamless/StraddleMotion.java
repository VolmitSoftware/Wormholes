package art.arcane.wormholes.modded.seamless;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.chunk.ChunkSource;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Runs vanilla's own entity collision with what a straddle adds to it, in an empty source level. */
final class StraddleMotion {
    private StraddleMotion() {
    }

    static Entity body(AABB bounds) {
        Entity entity = mock(Entity.class);
        when(entity.getBoundingBox()).thenReturn(bounds);
        when(entity.onGround()).thenReturn(true);
        when(entity.maxUpStep()).thenReturn(0.6F);
        return entity;
    }

    static Level destination(VoxelShape... blocks) {
        Level level = destination(true);
        when(level.getBlockCollisions(isNull(), any(AABB.class))).thenReturn(List.of(blocks));
        return level;
    }

    static Level destination(boolean loaded) {
        Level level = mock(Level.class);
        ChunkSource chunks = mock(ChunkSource.class);
        when(level.getChunkSource()).thenReturn(chunks);
        when(chunks.getChunkNow(anyInt(), anyInt())).thenReturn(loaded ? mock(LevelChunk.class) : null);
        return level;
    }

    static Vec3 collide(Entity entity, StraddleTracker.Straddle straddle, Vec3 movement) {
        Vec3 approach = StraddleDestination.approach(entity, straddle, movement);
        List<VoxelShape> colliders = StraddleDestination.colliders(List.of(), entity, straddle, approach);
        Level source = mock(Level.class);
        when(source.getWorldBorder()).thenReturn(mock(WorldBorder.class));
        when(source.getEntityCollisions(any(), any(AABB.class))).thenReturn(colliders);
        when(entity.level()).thenReturn(source);
        try {
            Field level = Entity.class.getDeclaredField("level");
            level.setAccessible(true);
            level.set(entity, source);
            Method collide = Entity.class.getDeclaredMethod("collide", Vec3.class);
            collide.setAccessible(true);
            return (Vec3) collide.invoke(entity, approach);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }
}
