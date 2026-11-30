package art.arcane.wormholes.network.view;

import art.arcane.optics.math.CellKeys;

import art.arcane.optics.math.BlockBox;

import art.arcane.wormholes.network.replication.ReplicationStreamKey;
import art.arcane.wormholes.portal.ProjectionRenderMode;

import org.bukkit.World;
import org.bukkit.entity.Pose;
import org.bukkit.util.BoundingBox;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

final class ViewSession extends ViewEntityState<Pose> {
    final UUID subscriptionId;
    /** The portal whose settings and lifetime govern this session; differs from portalId for a personal view. */
    final UUID sourcePortalId;
    final World world;
    final BlockBox box;
    volatile SessionDemand demand = SessionDemand.FULL;
    long nextEnvironmentTick;
    final Map<String, SessionDemand> peerDemands = new ConcurrentHashMap<>();
    final ProjectionRenderMode renderMode;
    final int centerChunkX;
    final int centerChunkZ;
    final List<long[]> columns;
    final List<Long> chunkKeys;
    final List<ReplicationStreamKey> streamKeys;
    final BoundingBox bounds;
    final Map<String, ViewServer.TimeDeliveryState> timeDeliveryStates = new ConcurrentHashMap<>();
    final Map<String, InitialSubscriptionProgress> initialSubscriptionProgress = new ConcurrentHashMap<>();
    final Map<String, Integer> initialSubscriptionFailures = new ConcurrentHashMap<String, Integer>();
    final AtomicBoolean entityCaptureRunning = new AtomicBoolean(false);
    final AtomicLong entityCaptureGeneration = new AtomicLong();
    volatile ViewServer.TicketLease ticketLease;
    volatile ViewServer.EntityCaptureToken activeEntityCapture;
    volatile int lastSkyDarken = -1;
    volatile int lastWeather = -1;

    ViewSession(UUID portalId, UUID sourcePortalId, World world, BlockBox box, ProjectionRenderMode renderMode,
                int centerChunkX, int centerChunkZ, double portalCenterX, double portalCenterY, double portalCenterZ) {
        super(portalId, new Center(portalCenterX, portalCenterY, portalCenterZ));
        this.subscriptionId = UUID.randomUUID();
        this.sourcePortalId = sourcePortalId;
        this.world = world;
        this.box = box;
        this.renderMode = renderMode == null ? ProjectionRenderMode.VENTICULAR : renderMode;
        this.centerChunkX = centerChunkX;
        this.centerChunkZ = centerChunkZ;
        this.columns = columnsFor(box);
        this.chunkKeys = chunkKeysFor(columns);
        this.streamKeys = streamKeysFor(portalId, world.getUID(), chunkKeys, this.renderMode);
        this.bounds = new BoundingBox(box.minX(), box.minY(), box.minZ(),
            box.maxX() + 1, box.maxY() + 1, box.maxZ() + 1);
    }

    boolean personal() {
        return !sourcePortalId.equals(portalId);
    }

    boolean containsChunk(int chunkX, int chunkZ) {
        for (long[] column : columns) {
            if ((int) column[0] == chunkX && (int) column[1] == chunkZ) {
                return true;
            }
        }
        return false;
    }

    ReplicationStreamKey streamFor(long chunkKey) {
        return new ReplicationStreamKey(portalId, world.getUID(), chunkKey, renderMode);
    }

    static List<long[]> columnsFor(BlockBox box) {
        List<long[]> columns = new ArrayList<>();
        for (int cx = box.minX() >> 4; cx <= box.maxX() >> 4; cx++) {
            for (int cz = box.minZ() >> 4; cz <= box.maxZ() >> 4; cz++) {
                columns.add(new long[]{cx, cz});
            }
        }
        long centerX = ((long) (box.minX() >> 4) + (box.maxX() >> 4)) / 2L;
        long centerZ = ((long) (box.minZ() >> 4) + (box.maxZ() >> 4)) / 2L;
        columns.sort(Comparator.comparingLong((long[] column) -> distanceSquared(column, centerX, centerZ))
            .thenComparingLong((long[] column) -> column[0])
            .thenComparingLong((long[] column) -> column[1]));
        return columns;
    }

    private static long distanceSquared(long[] column, long centerX, long centerZ) {
        long dx = column[0] - centerX;
        long dz = column[1] - centerZ;
        return dx * dx + dz * dz;
    }

    static List<Long> chunkKeysFor(List<long[]> columns) {
        List<Long> chunkKeys = new ArrayList<>(columns.size());
        for (long[] column : columns) {
            chunkKeys.add(CellKeys.chunkKey((int) column[0], (int) column[1]));
        }
        return List.copyOf(chunkKeys);
    }

    private static List<ReplicationStreamKey> streamKeysFor(UUID portalId, UUID worldId, List<Long> chunkKeys,
                                                             ProjectionRenderMode renderMode) {
        List<ReplicationStreamKey> streams = new ArrayList<>(chunkKeys.size());
        for (Long chunkKey : chunkKeys) {
            streams.add(new ReplicationStreamKey(portalId, worldId, chunkKey.longValue(), renderMode));
        }
        return List.copyOf(streams);
    }
}
