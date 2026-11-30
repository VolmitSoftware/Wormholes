package art.arcane.wormholes.network.view;

import art.arcane.optics.math.CellKeys;

import art.arcane.optics.math.BlockBox;

import art.arcane.optics.entity.EntityProfile;
import art.arcane.optics.stream.EnvironmentState;
import art.arcane.optics.light.SkyMath;

import art.arcane.wormholes.network.replication.ChunkBulk;
import art.arcane.wormholes.network.replication.BlockChange;
import art.arcane.wormholes.network.replication.ChunkDiffBatch;
import art.arcane.wormholes.network.replication.ReplicationStreamKey;
import art.arcane.wormholes.network.replication.RemoteChunkStore;
import art.arcane.wormholes.network.replication.SliceChanges;
import art.arcane.wormholes.network.replication.ViewMemoryBudget;
import art.arcane.optics.view.WorldChangeFilter;
import art.arcane.wormholes.portal.ProjectionRenderMode;
import art.arcane.optics.fidelity.BlockEntitySample;



import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import art.arcane.optics.entity.EntityDeltaCodec;
import art.arcane.optics.entity.EntitySnapshot;
import art.arcane.optics.stream.BiomeVisual;

public final class RemoteViewCache<B, M, E> {
    private static final int CHANGE_JOURNAL_CAPACITY = 4096;

    public static final class DecodedSlice<B> {
        private final int minX;
        private final int minY;
        private final int minZ;
        private final int sizeX;
        private final int sizeY;
        private final int layerCells;
        private final int gridMinX;
        private final int gridMinY;
        private final int gridMinZ;
        private final int gridSizeX;
        private final int gridSizeZ;
        private final B[] palette;
        private final String[] biomePalette;
        private final short[] biomes;
        private final StoredSlice source;

        private DecodedSlice(StoredSlice slice, B[] palette, String[] biomePalette) {
            this.source = slice;
            this.minX = slice.minX();
            this.minY = slice.minY();
            this.minZ = slice.minZ();
            this.sizeX = slice.sizeX();
            this.sizeY = slice.sizeY();
            this.layerCells = slice.layerCells();
            this.gridMinX = slice.minX() >> 2;
            this.gridMinY = slice.minY() >> 2;
            this.gridMinZ = slice.minZ() >> 2;
            this.gridSizeX = slice.biomeGridSizeX();
            this.gridSizeZ = slice.biomeGridSizeZ();
            this.palette = palette;
            this.biomePalette = biomePalette;
            this.biomes = slice.biomes();
        }

        public B blockAt(int x, int y, int z) {
            int layer = y - minY;
            int offset = (z - minZ) * sizeX + (x - minX);
            if ((layer | offset) < 0 || layer >= sizeY || offset >= layerCells) {
                return null;
            }
            int paletteIndex = source.blockIndex(layer, offset);
            return paletteIndex < palette.length ? palette[paletteIndex] : null;
        }

        public String biomeAt(int x, int y, int z) {
            int gx = (x >> 2) - gridMinX;
            int gy = (y >> 2) - gridMinY;
            int gz = (z >> 2) - gridMinZ;
            int index = ((gy * gridSizeZ) + gz) * gridSizeX + gx;
            if (index < 0 || index >= biomes.length) {
                return null;
            }
            int paletteIndex = biomes[index] & 0xFFFF;
            return paletteIndex < biomePalette.length ? biomePalette[paletteIndex] : null;
        }

        public BiomeVisual biomeVisualAt(int x, int y, int z) {
            String key = biomeAt(x, y, z);
            return key == null ? null : source.biomeVisuals().get(key);
        }

        public int lightAt(int x, int y, int z) {
            int layer = y - minY;
            int offset = (z - minZ) * sizeX + (x - minX);
            if ((layer | offset) < 0 || layer >= sizeY || offset >= layerCells) {
                return -1;
            }
            return source.light(layer, offset);
        }

        public BlockEntitySample blockEntityAt(int x, int y, int z) {
            return source.blockEntityAt(x, y, z);
        }
    }

    public static final class RemoteView<B, M, E> {
        private final String peerName;
        private final UUID portalId;
        private volatile BlockBox box;
        private volatile long lastUpdateMillis;
        private volatile long revision;
        private volatile int skyDarken;
        private volatile EnvironmentState environment;
        private volatile boolean storm;
        private volatile boolean thunder;
        private volatile boolean viewReady;
        private volatile UUID sourceWorldId;
        private volatile ProjectionRenderMode renderMode;
        private volatile List<EntitySnapshot> entities = List.of();
        private final Map<UUID, EntitySnapshot> lastEntityState = new ConcurrentHashMap<>();
        private final Map<UUID, Integer> stateVersions = new ConcurrentHashMap<>();
        private final Map<Long, DecodedSlice<B>> slices = new ConcurrentHashMap<>();
        private final Map<UUID, EntityProfile> profiles = new ConcurrentHashMap<>();
        private final Map<UUID, List<M>> entityMetadata = new ConcurrentHashMap<>();
        private final Map<UUID, List<E>> entityEquipment = new ConcurrentHashMap<>();
        private final Map<UUID, byte[]> lastMetadataBlobs = new ConcurrentHashMap<>();
        private final Map<UUID, byte[]> lastEquipmentBlobs = new ConcurrentHashMap<>();
        private final Map<UUID, byte[]> lastMapDataBlobs = new ConcurrentHashMap<>();
        private final Map<Long, Long> columnRevisions = new HashMap<>();
        private final long[] journalRevisions = new long[CHANGE_JOURNAL_CAPACITY];
        private final long[] journalKeys = new long[CHANGE_JOURNAL_CAPACITY];
        private final boolean[] journalColumns = new boolean[CHANGE_JOURNAL_CAPACITY];
        private int journalNext;
        private int journalSize;
        private long journalDroppedThrough = Long.MIN_VALUE;
        private long viewChangedAt = Long.MIN_VALUE;

        private RemoteView(String peerName, UUID portalId) {
            this.peerName = peerName;
            this.portalId = portalId;
        }

        public String getPeerName() {
            return peerName;
        }

        public UUID getPortalId() {
            return portalId;
        }

        public BlockBox getBox() {
            return box;
        }

        public long getLastUpdateMillis() {
            return lastUpdateMillis;
        }

        public DecodedSlice<B> sliceAt(int x, int z) {
            return slices.get(CellKeys.chunkKey(x >> 4, z >> 4));
        }

        public boolean hasData() {
            return box != null && !slices.isEmpty();
        }

        public List<EntitySnapshot> getEntities() {
            return entities;
        }

        public EntityProfile getProfile(UUID entityId) {
            return profiles.get(entityId);
        }

        public List<M> getMetadata(UUID entityId) {
            return entityMetadata.get(entityId);
        }

        public List<E> getEquipment(UUID entityId) {
            return entityEquipment.get(entityId);
        }

        public long getRevision() {
            return revision;
        }

        public synchronized long columnRevision(long chunkKey) {
            Long columnRevision = columnRevisions.get(chunkKey);
            return columnRevision == null ? 0L : columnRevision.longValue();
        }

        /**
         * Whether anything the filter cares about changed after {@code sinceRevision}. Cell changes are tested with
         * {@link WorldChangeFilter#affectsBlock}, whole-column changes with {@link WorldChangeFilter#affectsColumn},
         * so a filter that pads its cells by a margin also catches changes in the neighbouring column.
         */
        public synchronized boolean changedSince(long sinceRevision, WorldChangeFilter filter) {
            if (sinceRevision >= revision) {
                return false;
            }
            if (viewChangedAt > sinceRevision) {
                return true;
            }
            if (journalDroppedThrough > sinceRevision) {
                for (Map.Entry<Long, Long> column : columnRevisions.entrySet()) {
                    long key = column.getKey().longValue();
                    if (column.getValue().longValue() > sinceRevision && filter.affectsColumn(CellKeys.chunkX(key), CellKeys.chunkZ(key))) {
                        return true;
                    }
                }
                return false;
            }
            int index = journalNext;
            for (int visited = 0; visited < journalSize; visited++) {
                index = (index - 1) & (CHANGE_JOURNAL_CAPACITY - 1);
                if (journalRevisions[index] <= sinceRevision) {
                    break;
                }
                long key = journalKeys[index];
                boolean affected = journalColumns[index]
                    ? filter.affectsColumn(CellKeys.chunkX(key), CellKeys.chunkZ(key))
                    : filter.affectsBlock(CellKeys.unpackX(key), CellKeys.unpackY(key), CellKeys.unpackZ(key));
                if (affected) {
                    return true;
                }
            }
            return false;
        }

        private void columnChanged(long columnKey, SliceChanges changes) {
            revision++;
            columnRevisions.put(columnKey, revision);
            if (changes == null || changes.wholeColumn()) {
                journal(columnKey, true);
                return;
            }
            for (int i = 0; i < changes.cellCount(); i++) {
                journal(changes.cell(i), false);
            }
        }

        private void viewChanged() {
            revision++;
            viewChangedAt = revision;
        }

        private void journal(long key, boolean column) {
            if (journalSize == CHANGE_JOURNAL_CAPACITY) {
                journalDroppedThrough = journalRevisions[journalNext];
            } else {
                journalSize++;
            }
            journalRevisions[journalNext] = revision;
            journalKeys[journalNext] = key;
            journalColumns[journalNext] = column;
            journalNext = (journalNext + 1) & (CHANGE_JOURNAL_CAPACITY - 1);
        }

        public EnvironmentState environment() {
            return environment;
        }

        public int getSkyDarken() {
            return SkyMath.weatherDarken(skyDarken, storm, thunder);
        }

        public boolean hasStorm() {
            return storm;
        }

        public boolean isThundering() {
            return thunder;
        }

        public boolean isViewReady() {
            return viewReady;
        }

        public UUID getSourceWorldId() {
            return sourceWorldId;
        }

        public ProjectionRenderMode getRenderMode() {
            return renderMode;
        }

        public int getStateVersion(UUID entityId) {
            Integer version = stateVersions.get(entityId);
            return version == null ? 0 : version;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof RemoteView<?, ?, ?> view)) {
                return false;
            }
            return peerName.equals(view.peerName) && portalId.equals(view.portalId);
        }

        @Override
        public int hashCode() {
            return peerName.hashCode() * 31 + portalId.hashCode();
        }
    }

    private static final class CachedDecodedSlice<B> {
        private final StoredSlice source;
        private final int paletteSize;
        private final DecodedSlice<B> decoded;

        private CachedDecodedSlice(StoredSlice source, int paletteSize, DecodedSlice<B> decoded) {
            this.source = source;
            this.paletteSize = paletteSize;
            this.decoded = decoded;
        }
    }

    private final Map<String, RemoteView<B, M, E>> views = new ConcurrentHashMap<>();
    private final Map<String, B> parsedBlockData = new ConcurrentHashMap<>();
    private final Map<String, RemoteChunkStore> chunkStores = new ConcurrentHashMap<>();
    private final Map<String, Map<ReplicationStreamKey, CachedDecodedSlice<B>>> decodedSlices = new ConcurrentHashMap<>();
    private final Set<String> bulkDecodeErrorPeers = ConcurrentHashMap.newKeySet();
    private final Set<String> noViewPeers = ConcurrentHashMap.newKeySet();
    private final Set<String> publishedPeers = ConcurrentHashMap.newKeySet();
    private final Set<String> unparseableBlockStates = ConcurrentHashMap.newKeySet();
    private final RemoteViewCodec<B, M, E> codec;
    private final ViewMemoryBudget memoryBudget = new ViewMemoryBudget(ViewMemoryBudget.heapShare());
    private volatile int diffWindowSize;
    private volatile long resyncTimeoutMillis;

    public RemoteViewCache(RemoteViewCodec<B, M, E> codec, Options options) {
        this.codec = codec;
        this.diffWindowSize = options.diffWindowSize();
        this.resyncTimeoutMillis = options.resyncTimeoutMillis();
    }

    public RemoteChunkStore chunkStore(String peerName) {
        RemoteChunkStore store = chunkStores.computeIfAbsent(
            peerName,
            ignored -> new RemoteChunkStore(codec::blockEntityCandidate, new RemoteChunkStore.Options(diffWindowSize, resyncTimeoutMillis),
                memoryBudget)
        );
        store.applySettings(diffWindowSize, resyncTimeoutMillis);
        return store;
    }

    public void applyReplicationSettings(int diffWindowSize, long resyncTimeoutMillis) {
        this.diffWindowSize = diffWindowSize;
        this.resyncTimeoutMillis = resyncTimeoutMillis;
        for (RemoteChunkStore store : chunkStores.values()) {
            store.applySettings(diffWindowSize, resyncTimeoutMillis);
        }
    }

    public RemoteChunkStore chunkStoreIfPresent(String peerName) {
        return chunkStores.get(peerName);
    }

    public ViewMemoryBudget memoryBudget() {
        return memoryBudget;
    }

    public void clearChunkStore(String peerName) {
        RemoteChunkStore removed = chunkStores.remove(peerName);
        if (removed != null) {
            removed.close();
        }
        decodedSlices.remove(peerName);
    }

    public void applyChunkBulk(String peerName, List<ChunkBulk> bulks) {
        if (bulks == null || bulks.isEmpty()) {
            return;
        }
        RemoteChunkStore store = chunkStore(peerName);
        for (ChunkBulk bulk : bulks) {
            try {
                RemoteChunkStore.ReplicatedChunk chunk = store.applyBulk(bulk);
                publishSliceToViews(peerName, chunk, null);
            } catch (IOException e) {
                if (bulkDecodeErrorPeers.add(peerName)) {
                    codec.warning("[view] CHUNK_BULK decode failed for peer " + peerName + ": " + e.getMessage() + " (further decode-error logs for this peer suppressed)", e);
                }
            }
        }
    }

    public List<RemoteChunkStore.ApplyOutcome> applyChunkDiff(String peerName, List<ChunkDiffBatch> batches) {
        if (batches == null || batches.isEmpty()) {
            return List.of();
        }
        RemoteChunkStore store = chunkStore(peerName);
        List<RemoteChunkStore.ApplyOutcome> outcomes = new ArrayList<>(batches.size());
        SliceChanges changes = new SliceChanges();
        for (ChunkDiffBatch batch : batches) {
            changes.reset();
            RemoteChunkStore.ApplyOutcome outcome = store.applyDiff(batch, changes);
            outcomes.add(outcome);
            if (outcome.changed()) {
                RemoteChunkStore.ReplicatedChunk chunk = store.get(batch.stream());
                if (chunk != null) {
                    publishSliceToViews(peerName, chunk, changes);
                }
            }
        }
        return outcomes;
    }

    private void publishSliceToViews(String peerName, RemoteChunkStore.ReplicatedChunk chunk, SliceChanges changes) {
        if (chunk == null) {
            return;
        }
        StoredSlice slice = chunk.slice();
        if (slice == null) {
            return;
        }
        ReplicationStreamKey stream = chunk.stream();
        long columnKey = stream.chunkKey();
        DecodedSlice<B> decoded = decodedSliceFor(peerName, stream, slice);
        RemoteView<B, M, E> view = views.get(key(peerName, stream.portalId()));
        boolean matched = view != null;
        if (view != null) {
            synchronized (view) {
                boolean switched = !stream.sourceWorldId().equals(view.sourceWorldId) || stream.renderMode() != view.renderMode;
                if (switched) {
                    view.slices.clear();
                    view.columnRevisions.clear();
                    view.viewChanged();
                    view.box = null;
                    view.viewReady = false;
                    view.sourceWorldId = stream.sourceWorldId();
                    view.renderMode = stream.renderMode();
                }
                BlockBox existing = view.box;
                BlockBox sliceBox = BlockBox.spanning(slice.minX(), slice.minY(), slice.minZ(),
                    slice.minX() + slice.sizeX() - 1, slice.minY() + slice.sizeY() - 1, slice.minZ() + slice.sizeZ() - 1);
                if (existing == null) {
                    view.box = sliceBox;
                } else if (!columnIntersectsBox(columnKey, existing)) {
                    view.box = existing.union(sliceBox);
                }
                view.slices.put(columnKey, decoded);
                view.columnChanged(columnKey, switched ? null : changes);
                view.lastUpdateMillis = System.currentTimeMillis();
            }
        }
        if (matched) {
            if (publishedPeers.add(peerName)) {
                codec.debug(() -> "[view] first remote chunk slice published to projector for peer " + peerName + " (block data is flowing)");
            }
        } else if (noViewPeers.add(peerName)) {
            codec.warning("[view] received remote chunk slices for peer " + peerName + " but no projector view is subscribed to it (peer-name mismatch or no active subscription)", null);
        }
    }

    private static boolean columnIntersectsBox(long columnKey, BlockBox box) {
        int chunkX = CellKeys.chunkX(columnKey);
        int chunkZ = CellKeys.chunkZ(columnKey);
        int minChunkX = box.minX() >> 4;
        int maxChunkX = box.maxX() >> 4;
        int minChunkZ = box.minZ() >> 4;
        int maxChunkZ = box.maxZ() >> 4;
        return chunkX >= minChunkX && chunkX <= maxChunkX && chunkZ >= minChunkZ && chunkZ <= maxChunkZ;
    }

    public RemoteView<B, M, E> getOrCreate(String peerName, UUID portalId) {
        return views.computeIfAbsent(key(peerName, portalId), k -> new RemoteView<>(peerName, portalId));
    }

    public RemoteView<B, M, E> get(String peerName, UUID portalId) {
        return views.get(key(peerName, portalId));
    }

    public void remove(String peerName, UUID portalId) {
        RemoteView<B, M, E> removed = views.remove(key(peerName, portalId));
        if (removed == null) {
            return;
        }
        RemoteChunkStore store = chunkStores.get(peerName);
        if (store == null) {
            return;
        }
        for (ReplicationStreamKey stream : store.streams()) {
            if (stream.portalId().equals(portalId)) {
                store.remove(stream);
            }
        }
        Map<ReplicationStreamKey, CachedDecodedSlice<B>> peerSlices = decodedSlices.get(peerName);
        if (peerSlices != null) {
            peerSlices.keySet().removeIf(stream -> stream.portalId().equals(portalId));
        }
    }

    /** Drops the view's chunks whose column lies outside the box the stream now covers. */
    public void prune(String peerName, UUID portalId, BlockBox keep) {
        RemoteChunkStore store = chunkStores.get(peerName);
        if (store != null) {
            for (ReplicationStreamKey stream : store.streams()) {
                if (stream.portalId().equals(portalId) && !columnIntersectsBox(stream.chunkKey(), keep)) {
                    store.remove(stream);
                }
            }
        }
        Map<ReplicationStreamKey, CachedDecodedSlice<B>> peerSlices = decodedSlices.get(peerName);
        if (peerSlices != null) {
            peerSlices.keySet().removeIf(stream -> stream.portalId().equals(portalId)
                && !columnIntersectsBox(stream.chunkKey(), keep));
        }
        RemoteView<B, M, E> view = views.get(key(peerName, portalId));
        if (view == null) {
            return;
        }
        synchronized (view) {
            if (!view.slices.keySet().removeIf(column -> !columnIntersectsBox(column.longValue(), keep))) {
                return;
            }
            BlockBox held = view.box;
            view.box = held == null || view.slices.isEmpty() ? null : BlockBox.spanning(
                Math.max(held.minX(), keep.minX() & ~15), held.minY(), Math.max(held.minZ(), keep.minZ() & ~15),
                Math.min(held.maxX(), keep.maxX() | 15), held.maxY(), Math.min(held.maxZ(), keep.maxZ() | 15));
            view.revision++;
        }
    }

    public void markViewReady(String peerName, UUID portalId) {
        RemoteView<B, M, E> view = views.computeIfAbsent(key(peerName, portalId), k -> new RemoteView<>(peerName, portalId));
        view.viewReady = true;
        view.lastUpdateMillis = System.currentTimeMillis();
    }

    public boolean isViewReady(UUID portalId) {
        if (portalId == null) {
            return false;
        }
        for (RemoteView<B, M, E> view : views.values()) {
            if (view.portalId.equals(portalId) && view.viewReady) {
                return true;
            }
        }
        return false;
    }

    public boolean hasSlicesFor(UUID portalId) {
        if (portalId == null) {
            return false;
        }
        for (RemoteView<B, M, E> view : views.values()) {
            if (view.portalId.equals(portalId) && !view.slices.isEmpty()) {
                return true;
            }
        }
        return false;
    }

    public void applyWeather(String peerName, UUID portalId, boolean storm, boolean thunder) {
        RemoteView<B, M, E> view = views.get(key(peerName, portalId));
        if (view == null) {
            return;
        }
        synchronized (view) {
            if (view.storm == storm && view.thunder == thunder) {
                return;
            }
            view.storm = storm;
            view.thunder = thunder;
            view.viewChanged();
        }
    }

    public void applyEnvironment(String peerName, UUID portalId, EnvironmentState environment) {
        RemoteView<B, M, E> view = views.get(key(peerName, portalId));
        if (view != null) {
            view.environment = environment;
            view.lastUpdateMillis = System.currentTimeMillis();
        }
    }

    public void applyTime(String peerName, UUID portalId, int skyDarken) {
        RemoteView<B, M, E> view = views.get(key(peerName, portalId));
        if (view == null) {
            return;
        }
        view.skyDarken = Math.max(0, Math.min(11, skyDarken));
        view.lastUpdateMillis = System.currentTimeMillis();
    }

    public void applyEntities(String peerName, UUID portalId, List<EntitySnapshot> entities, List<UUID> presentIds) {
        RemoteView<B, M, E> view = views.get(key(peerName, portalId));
        if (view == null) {
            return;
        }
        for (EntitySnapshot incoming : entities) {
            EntitySnapshot lastKnown = view.lastEntityState.get(incoming.id());
            if (!canApplyEntityUpdate(incoming, lastKnown)) {
                continue;
            }
            EntitySnapshot full = EntityDeltaCodec.applyDelta(incoming, lastKnown);
            view.lastEntityState.put(incoming.id(), full);
            if (full.isPlayer() && full.playerName() != null && !full.playerName().isEmpty()) {
                EntityProfile previous = view.profiles.get(full.id());
                String textureValue = full.hasTextures() ? full.textureValue() : previous == null ? "" : previous.textureValue();
                String textureSignature = full.hasTextures() ? full.textureSignature() : previous == null ? "" : previous.textureSignature();
                view.profiles.put(full.id(), new EntityProfile(full.playerName(), textureValue, textureSignature));
            }
            boolean stateChanged = false;
            int presentMask = incoming.presentMask();
            boolean metadataIncluded = incoming.isFull() || (presentMask & EntitySnapshot.FIELD_METADATA) != 0;
            boolean equipmentIncluded = incoming.isFull() || (presentMask & EntitySnapshot.FIELD_EQUIPMENT) != 0;
            boolean mapDataIncluded = incoming.isFull() || (presentMask & EntitySnapshot.FIELD_MAP_DATA) != 0;
            if (metadataIncluded && full.metadata() != null && full.metadata().length > 0
                && blobChanged(view.lastMetadataBlobs.get(full.id()), full.metadata())) {
                try {
                    view.entityMetadata.put(full.id(), codec.metadata(full.metadata()));
                    view.lastMetadataBlobs.put(full.id(), full.metadata());
                    stateChanged = true;
                } catch (Throwable ignored) {
                }
            }
            if (equipmentIncluded && full.equipment() != null && full.equipment().length > 0
                && blobChanged(view.lastEquipmentBlobs.get(full.id()), full.equipment())) {
                try {
                    view.entityEquipment.put(full.id(), codec.equipment(full.equipment()));
                    view.lastEquipmentBlobs.put(full.id(), full.equipment());
                    stateChanged = true;
                } catch (Throwable ignored) {
                }
            }
            if (mapDataIncluded) {
                byte[] previousMapData = view.lastMapDataBlobs.get(full.id());
                byte[] currentMapData = full.mapData();
                if (currentMapData != null && currentMapData.length > 0
                    && blobChanged(previousMapData, currentMapData)) {
                    view.lastMapDataBlobs.put(full.id(), currentMapData);
                    stateChanged = true;
                } else if ((currentMapData == null || currentMapData.length == 0)
                    && previousMapData != null && previousMapData.length > 0) {
                    view.lastMapDataBlobs.remove(full.id());
                    stateChanged = true;
                }
            }
            if (stateChanged) {
                view.stateVersions.merge(full.id(), 1, Integer::sum);
            }
        }
        if (presentIds != null) {
            Set<UUID> present = new HashSet<>(presentIds);
            view.profiles.keySet().retainAll(present);
            view.entityMetadata.keySet().retainAll(present);
            view.entityEquipment.keySet().retainAll(present);
            view.stateVersions.keySet().retainAll(present);
            view.lastEntityState.keySet().retainAll(present);
            view.lastMetadataBlobs.keySet().retainAll(present);
            view.lastEquipmentBlobs.keySet().retainAll(present);
            view.lastMapDataBlobs.keySet().retainAll(present);
        }
        view.entities = List.copyOf(view.lastEntityState.values());
        view.lastUpdateMillis = System.currentTimeMillis();
    }

    static boolean canApplyEntityUpdate(EntitySnapshot incoming, EntitySnapshot lastKnown) {
        return incoming.isFull()
            || (lastKnown != null && incoming.sequence() == ((lastKnown.sequence() + 1) & 0xFFFF));
    }

    public void clear() {
        views.clear();
        for (String peerName : List.copyOf(chunkStores.keySet())) {
            clearChunkStore(peerName);
        }
        decodedSlices.clear();
    }

    private DecodedSlice<B> decodedSliceFor(String peerName, ReplicationStreamKey stream, StoredSlice slice) {
        Map<ReplicationStreamKey, CachedDecodedSlice<B>> byStream = decodedSlices.computeIfAbsent(peerName, ignored -> new ConcurrentHashMap<>());
        CachedDecodedSlice<B> cached = byStream.get(stream);
        int paletteSize = slice.palette().size();
        if (cached != null && cached.source == slice && cached.paletteSize == paletteSize) {
            return cached.decoded;
        }
        DecodedSlice<B> decoded = decode(slice);
        byStream.put(stream, new CachedDecodedSlice<>(slice, paletteSize, decoded));
        return decoded;
    }

    private DecodedSlice<B> decode(StoredSlice slice) {
        B[] palette = codec.palette(slice.palette().size());
        for (int i = 0; i < palette.length; i++) {
            palette[i] = parseBlockData(slice.palette().get(i));
        }
        String[] biomePalette = slice.biomePalette().toArray(new String[0]);
        return new DecodedSlice<>(slice, palette, biomePalette);
    }

    private B parseBlockData(String stateString) {
        if (BlockChange.OCCLUDED_STATE.equals(stateString)) {
            return codec.occluded();
        }
        B cached = parsedBlockData.get(stateString);
        if (cached != null) {
            return cached;
        }
        B parsed;
        try {
            parsed = codec.parseBlock(stateString);
        } catch (RuntimeException e) {
            parsed = codec.air();
            if (unparseableBlockStates.size() < 8 && unparseableBlockStates.add(stateString)) {
                codec.warning("[view] remote block state did not parse, rendering AIR: '" + stateString + "' (" + e.getMessage() + ")", e);
            }
        }
        if (parsedBlockData.size() < 65536) {
            parsedBlockData.put(stateString, parsed);
        }
        return parsed;
    }

    static boolean blobChanged(byte[] previousBlob, byte[] incomingBlob) {
        return previousBlob == null || !java.util.Arrays.equals(previousBlob, incomingBlob);
    }

    private static String key(String peerName, UUID portalId) {
        return peerName + ":" + portalId;
    }
    public record Options(int diffWindowSize, long resyncTimeoutMillis) {
        public static Options defaults() {
            return new Options(RemoteChunkStore.DEFAULT_DIFF_WINDOW_SIZE, RemoteChunkStore.DEFAULT_RESYNC_TIMEOUT_MS);
        }
    }
}
