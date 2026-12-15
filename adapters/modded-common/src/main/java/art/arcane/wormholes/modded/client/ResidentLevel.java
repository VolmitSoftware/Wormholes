package art.arcane.wormholes.modded.client;

import art.arcane.wormholes.modded.mixin.client.PreparedPacketAccess;
import art.arcane.wormholes.network.client.TravelMessage;
import it.unimi.dsi.fastutil.objects.Reference2LongOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReferenceArray;

import static net.minecraft.world.level.chunk.status.ChunkStatus.FULL;

final class ResidentLevel {
    static final int LIGHT_SECTION_BYTES = 2 * 2048;

    private final ClientLevel level;
    private final TravelMessage.TravelWorld world;
    private int handle;
    private int viewRadius;
    private TravelMessage.TravelCoordinate center;
    private long used;
    private Vec3 particleEye;
    private boolean particleView;

    /** {@link #columnBytes} of each loaded column, dropped when the column changes. */
    private final Reference2LongOpenHashMap<LevelChunk> columns = new Reference2LongOpenHashMap<>();

    void viewedFrom(Vec3 eye) {
        particleEye = eye;
        particleView = true;
    }

    Vec3 particleEye() {
        return particleEye;
    }

    boolean consumeParticleView() {
        if (!particleView) {
            particleEye = null;
            return false;
        }
        particleView = false;
        return true;
    }

    ResidentLevel(ClientLevel level, TravelMessage.TravelWorld world) {
        this.level = level;
        this.world = world;
        columns.defaultReturnValue(-1L);
    }

    static void discardEntities(ClientLevel level) {
        List<Entity> entities = new ArrayList<>();
        for (Entity entity : level.entitiesForRendering()) {
            entities.add(entity);
        }
        for (Entity entity : entities) {
            level.removeEntity(entity.getId(), Entity.RemovalReason.DISCARDED);
        }
    }

    static long estimate(ClientLevel level) {
        AtomicReferenceArray<LevelChunk> columns = ((PreparedChunkColumns) level.getChunkSource()).wormholes$columns();
        if (columns == null) {
            return 0L;
        }
        long bytes = 0L;
        for (int index = 0; index < columns.length(); index++) {
            LevelChunk column = columns.get(index);
            if (column != null) {
                bytes += columnBytes(column);
            }
        }
        return bytes;
    }

    /** {@link #estimate(ClientLevel)} of this level, measuring only the columns that changed since the last call. */
    long bytes() {
        AtomicReferenceArray<LevelChunk> loaded = ((PreparedChunkColumns) level.getChunkSource()).wormholes$columns();
        if (loaded == null) {
            columns.clear();
            return 0L;
        }
        long bytes = 0L;
        int present = 0;
        for (int index = 0; index < loaded.length(); index++) {
            LevelChunk column = loaded.get(index);
            if (column == null) {
                continue;
            }
            present++;
            long measured = columns.getLong(column);
            if (measured < 0L) {
                measured = columnBytes(column);
                columns.put(column, measured);
            }
            bytes += measured;
        }
        if (columns.size() > present * 2 + 64) {
            columns.clear();
        }
        return bytes;
    }

    void columnChanged(int chunkX, int chunkZ) {
        LevelChunk column = level.getChunkSource().getChunk(chunkX, chunkZ, FULL, false);
        if (column != null) {
            columns.removeLong(column);
        }
    }

    private static long columnBytes(LevelChunk column) {
        long bytes = 0L;
        for (LevelChunkSection section : column.getSections()) {
            bytes += section.getSerializedSize() + LIGHT_SECTION_BYTES;
        }
        return bytes;
    }

    ClientLevel level() {
        return level;
    }

    TravelMessage.TravelWorld world() {
        return world;
    }

    int handle() {
        return handle;
    }

    boolean bound() {
        return handle != 0;
    }

    long used() {
        return used;
    }

    int viewRadius() {
        return viewRadius;
    }

    TravelMessage.TravelCoordinate center() {
        return center;
    }

    void bind(TravelMessage.RemoteLevelOpen open, long stamp) {
        handle = open.levelHandle();
        viewRadius = open.viewRadius();
        center = open.center();
        used = stamp;
        level.getChunkSource().updateViewRadius(((PreparedPacketAccess) Minecraft.getInstance().getConnection()).wormholes$chunkRadius());
        level.getChunkSource().updateViewCenter(center.x(), center.z());
        level.setRainLevel(open.environment().sky().rain());
        level.setThunderLevel(open.environment().sky().thunder());
    }

    void unbind(long stamp) {
        handle = 0;
        particleEye = null;
        particleView = false;
        used = stamp;
    }

    void touch(long stamp) {
        used = stamp;
    }

    boolean overlaps(TravelMessage.RemoteLevelOpen open) {
        if (!ClientArrivalPreparation.matchesWorld(open.world(), world)) {
            return false;
        }
        var chunks = level.getChunkSource();
        if (chunks.getChunk(open.center().x(), open.center().z(), FULL, false) != null) {
            return true;
        }
        int radius = open.viewRadius();
        for (int dz = -radius; dz <= radius; dz++) {
            for (int dx = -radius; dx <= radius; dx++) {
                if ((dx != 0 || dz != 0) && chunks.getChunk(open.center().x() + dx, open.center().z() + dz, FULL, false) != null) {
                    return true;
                }
            }
        }
        return false;
    }
}
