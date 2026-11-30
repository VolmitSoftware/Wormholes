package art.arcane.wormholes.network.replication;

import art.arcane.wormholes.network.view.StoredSlice;
import art.arcane.wormholes.network.view.ViewSlice;
import art.arcane.optics.math.CellKeys;
import art.arcane.optics.fidelity.BlockEntitySample;

import java.util.function.Predicate;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

public final class RemoteChunkStore {
    public static final int DEFAULT_DIFF_WINDOW_SIZE = 32;
    public static final long DEFAULT_RESYNC_TIMEOUT_MS = 5_000L;

    public static final class ReplicatedChunk {
        private final ReplicationStreamKey stream;
        private volatile StoredSlice slice;
        private volatile long lastAppliedSeq;
        private volatile long firstGapMillis;
        private final TreeMap<Long, ChunkDiffBatch> pending = new TreeMap<>();
        private final HashMap<String, Integer> paletteLookup = new HashMap<>(32);
        private long cachedContentHash;
        private boolean contentHashValid;
        private long accountedBytes;
        private boolean removed;

        private ReplicatedChunk(ReplicationStreamKey stream) {
            this.stream = stream;
        }

        public ReplicationStreamKey stream() {
            return stream;
        }

        public StoredSlice slice() {
            return slice;
        }

        public long lastAppliedSeq() {
            return lastAppliedSeq;
        }
    }

    private volatile int diffWindowSize;
    private volatile long resyncTimeoutMillis;
    private volatile boolean closed;
    private final Map<ReplicationStreamKey, ReplicatedChunk> chunks = new ConcurrentHashMap<>();
    private final AtomicLong retainedBytes = new AtomicLong();
    private final ViewMemoryBudget budget;
    private final Predicate<String> blockEntityClassifier;
    private final Map<String, Boolean> blockEntityStates = new ConcurrentHashMap<>();

    /**
     * A store that stops taking new chunks once the shared budget is full. A wide view of a tall world is
     * tens of kilobytes per column, and peers that keep sending would otherwise fill the heap of the server
     * that only displays them.
     */
    public RemoteChunkStore(Predicate<String> blockEntityClassifier, Options options, ViewMemoryBudget budget) {
        this.budget = budget;
        this.blockEntityClassifier = blockEntityClassifier;
        applySettings(options.diffWindowSize(), options.resyncTimeoutMillis());
    }

    public void applySettings(int diffWindowSize, long resyncTimeoutMillis) {
        this.diffWindowSize = Math.max(1, diffWindowSize);
        this.resyncTimeoutMillis = Math.max(0L, resyncTimeoutMillis);
    }

    public int diffWindowSize() {
        return diffWindowSize;
    }

    public long resyncTimeoutMillis() {
        return resyncTimeoutMillis;
    }

    public ViewMemoryBudget budget() {
        return budget;
    }

    public ReplicatedChunk get(ReplicationStreamKey stream) {
        return chunks.get(stream);
    }

    public List<ReplicationStreamKey> streams() {
        return new ArrayList<>(chunks.keySet());
    }

    /**
     * The slice declares its own layout, so the sender's capability set does not have to be re-derived here.
     * Returns null when the bulk was older than what is already held, or the store was closed.
     */
    public ReplicatedChunk applyBulk(ChunkBulk bulk) throws IOException {
        if (budget.full() && !chunks.containsKey(bulk.stream())) {
            throw new IOException("remote view store is full at " + (budget.retainedBytes() >> 20) + " MiB; chunk not stored");
        }
        ViewSlice decoded = ViewSlice.read(new DataInputStream(new ByteArrayInputStream(bulk.bulkPayload())));
        validateSliceStream(decoded, bulk.stream());
        StoredSlice stored = StoredSlice.of(decoded);
        while (true) {
            if (closed) {
                return null;
            }
            ReplicatedChunk chunk = chunks.computeIfAbsent(bulk.stream(), ReplicatedChunk::new);
            synchronized (chunk) {
                if (chunk.removed) {
                    // remove() took this entry out of the map after it was looked up. Bytes counted
                    // against it would never be released, so the bulk goes to a fresh entry.
                    continue;
                }
                if (closed) {
                    chunks.remove(bulk.stream(), chunk);
                    chunk.removed = true;
                    return null;
                }
                if (chunk.slice != null && bulk.sequence() < chunk.lastAppliedSeq) {
                    // A stale re-bulk that arrived after newer diffs were already applied; ignore it so it
                    // cannot rewind the chunk to an older state.
                    return null;
                }
                chunk.slice = stored;
                chunk.paletteLookup.clear();
                List<String> palette = stored.palette();
                for (int i = 0; i < palette.size(); i++) {
                    chunk.paletteLookup.putIfAbsent(palette.get(i), i);
                }
                chunk.contentHashValid = false;
                chunk.lastAppliedSeq = bulk.sequence();
                chunk.firstGapMillis = 0L;
                // Drop diffs this bulk already supersedes, but KEEP any buffered diffs newer than the bulk
                // and re-apply them, so an in-flight change (e.g. a block break) survives a re-bulk instead
                // of being silently cleared.
                chunk.pending.headMap(bulk.sequence() + 1L).clear();
                drainBuffered(chunk, new SliceChanges());
                account(chunk);
                return chunk;
            }
        }
    }

    /**
     * {@code applied} means the batch was accepted (applied, buffered, or already superseded); {@code changed}
     * means slice content actually changed, with the changed cells written to {@code changes}.
     */
    public ApplyOutcome applyDiff(ChunkDiffBatch batch, SliceChanges changes) {
        ReplicatedChunk chunk = chunks.get(batch.stream());
        if (chunk == null) {
            return new ApplyOutcome(false, false, true, batch.stream(), 0L);
        }
        synchronized (chunk) {
            long expected = chunk.lastAppliedSeq + 1L;
            if (batch.sequence() < expected) {
                return new ApplyOutcome(true, false, false, batch.stream(), chunk.lastAppliedSeq);
            }
            if (batch.sequence() == expected) {
                boolean changed = applyBatchToSlice(chunk, batch, changes);
                chunk.lastAppliedSeq = batch.sequence();
                changed |= drainBuffered(chunk, changes);
                if (chunk.pending.isEmpty()) {
                    chunk.firstGapMillis = 0L;
                }
                if (changed) {
                    account(chunk);
                }
                return new ApplyOutcome(true, changed, false, batch.stream(), chunk.lastAppliedSeq);
            }
            chunk.pending.put(batch.sequence(), batch);
            if (chunk.firstGapMillis == 0L) {
                chunk.firstGapMillis = System.currentTimeMillis();
            }
            if (chunk.pending.size() > diffWindowSize) {
                long expectedSequence = chunk.lastAppliedSeq + 1L;
                chunk.pending.clear();
                chunk.firstGapMillis = 0L;
                return new ApplyOutcome(false, false, true, batch.stream(), expectedSequence);
            }
            return new ApplyOutcome(true, false, false, batch.stream(), chunk.lastAppliedSeq);
        }
    }

    public List<ChunkResyncRequest> collectTimeouts(long nowMillis) {
        List<ChunkResyncRequest> requests = new ArrayList<>();
        for (ReplicatedChunk chunk : chunks.values()) {
            synchronized (chunk) {
                if (chunk.firstGapMillis == 0L || chunk.pending.isEmpty()) {
                    continue;
                }
                if (nowMillis - chunk.firstGapMillis < resyncTimeoutMillis) {
                    continue;
                }
                long expectedSequence = chunk.lastAppliedSeq + 1L;
                chunk.pending.clear();
                chunk.firstGapMillis = 0L;
                requests.add(new ChunkResyncRequest(chunk.stream(), expectedSequence));
            }
        }
        return requests;
    }

    public long hashAt(ReplicationStreamKey stream) {
        ReplicatedChunk chunk = chunks.get(stream);
        if (chunk == null) {
            return 0L;
        }
        synchronized (chunk) {
            StoredSlice slice = chunk.slice;
            if (slice == null) {
                return 0L;
            }
            if (!chunk.contentHashValid) {
                chunk.cachedContentHash = slice.contentHash();
                chunk.contentHashValid = true;
            }
            return chunk.cachedContentHash;
        }
    }

    public void remove(ReplicationStreamKey stream) {
        ReplicatedChunk removed = chunks.remove(stream);
        if (removed == null) {
            return;
        }
        synchronized (removed) {
            removed.slice = null;
            account(removed);
            removed.removed = true;
        }
    }

    public void clear() {
        for (ReplicationStreamKey stream : streams()) {
            remove(stream);
        }
    }

    public void close() {
        closed = true;
        clear();
    }

    public long retainedBytes() {
        return retainedBytes.get();
    }

    public int chunkCount() {
        return chunks.size();
    }

    public List<ReplicationStreamKey> mismatches(List<ChunkHashProbe.ChunkHashEntry> entries) {
        List<ReplicationStreamKey> mismatchKeys = new ArrayList<>();
        for (ChunkHashProbe.ChunkHashEntry entry : entries) {
            ReplicatedChunk chunk = chunks.get(entry.stream());
            if (chunk == null) {
                // A full store refused this chunk; asking for it again only has the peer resend what is refused again.
                if (!budget.full()) {
                    mismatchKeys.add(entry.stream());
                }
                continue;
            }
            if (chunk.lastAppliedSeq < entry.sequence()) {
                mismatchKeys.add(entry.stream());
                continue;
            }
            if (entry.hash() == 0L) {
                continue;
            }
            long localHash = hashAt(entry.stream());
            if (localHash != entry.hash()) {
                mismatchKeys.add(entry.stream());
            }
        }
        return Collections.unmodifiableList(mismatchKeys);
    }

    public record ApplyOutcome(boolean applied, boolean changed, boolean resyncRequested, ReplicationStreamKey stream,
                               long expectedSequenceOrLastApplied) {
    }

    private void account(ReplicatedChunk chunk) {
        StoredSlice slice = chunk.slice;
        long bytes = slice == null ? 0L : slice.retainedBytes();
        long delta = bytes - chunk.accountedBytes;
        if (delta == 0L) {
            return;
        }
        chunk.accountedBytes = bytes;
        retainedBytes.addAndGet(delta);
        budget.add(delta);
    }

    private static void validateSliceStream(ViewSlice slice, ReplicationStreamKey stream) throws IOException {
        int expectedChunkX = CellKeys.chunkX(stream.chunkKey());
        int expectedChunkZ = CellKeys.chunkZ(stream.chunkKey());
        long maxX = (long) slice.minX() + slice.sizeX() - 1L;
        long maxZ = (long) slice.minZ() + slice.sizeZ() - 1L;
        if ((slice.minX() >> 4) != expectedChunkX || (slice.minZ() >> 4) != expectedChunkZ
            || (maxX >> 4) != expectedChunkX || (maxZ >> 4) != expectedChunkZ) {
            throw new IOException("View slice coordinates do not match replication stream chunk");
        }
    }

    private boolean drainBuffered(ReplicatedChunk chunk, SliceChanges changes) {
        boolean changed = false;
        while (!chunk.pending.isEmpty()) {
            Map.Entry<Long, ChunkDiffBatch> head = chunk.pending.firstEntry();
            long expected = chunk.lastAppliedSeq + 1L;
            if (head.getKey() < expected) {
                chunk.pending.pollFirstEntry();
                continue;
            }
            if (head.getKey() > expected) {
                return changed;
            }
            chunk.pending.pollFirstEntry();
            changed |= applyBatchToSlice(chunk, head.getValue(), changes);
            chunk.lastAppliedSeq = head.getKey();
        }
        return changed;
    }

    private boolean applyBatchToSlice(ReplicatedChunk chunk, ChunkDiffBatch batch, SliceChanges changes) {
        StoredSlice current = chunk.slice;
        if (current == null) {
            return false;
        }
        boolean changed = false;
        int chunkMinX = CellKeys.chunkX(chunk.stream().chunkKey()) << 4;
        int chunkMinZ = CellKeys.chunkZ(chunk.stream().chunkKey()) << 4;
        for (BlockChange change : batch.blocks()) {
            int worldX = chunkMinX + BlockChange.unpackX(change.packedXyz());
            int worldZ = chunkMinZ + BlockChange.unpackZ(change.packedXyz());
            int worldY = BlockChange.unpackY(change.packedXyz());
            if (!current.contains(worldX, worldY, worldZ)) {
                continue;
            }
            int cellIndex = current.cellIndex(worldX, worldY, worldZ);
            int paletteIndex = resolvePaletteIndex(chunk, current, change.state());
            if (paletteIndex < 0) {
                continue;
            }
            boolean cellChanged = current.setBlock(cellIndex, paletteIndex);
            if (!current.blockEntities().isEmpty() && !blockEntityCandidate(change.state())
                && current.blockEntities().remove(Long.valueOf(CellKeys.pack(worldX, worldY, worldZ))) != null) {
                cellChanged = true;
            }
            if (cellChanged) {
                changes.cell(worldX, worldY, worldZ);
                changed = true;
            }
        }
        for (LightDiff diff : batch.lights()) {
            changed |= applyLightDiff(current, diff, changes);
        }
        for (BlockEntityDiff diff : batch.entities()) {
            int worldX = chunkMinX + BlockChange.unpackX(diff.packedXyz());
            int worldZ = chunkMinZ + BlockChange.unpackZ(diff.packedXyz());
            int worldY = BlockChange.unpackY(diff.packedXyz());
            if (!current.contains(worldX, worldY, worldZ)) {
                continue;
            }
            BlockEntitySample sample;
            try {
                sample = BlockEntitySample.decode(diff.nbt());
            } catch (IOException | RuntimeException unreadable) {
                continue;
            }
            BlockEntitySample previous = current.blockEntities().put(Long.valueOf(CellKeys.pack(worldX, worldY, worldZ)), sample);
            if (!sample.equals(previous)) {
                changes.cell(worldX, worldY, worldZ);
                changed = true;
            }
        }
        if (changed) {
            chunk.contentHashValid = false;
        }
        return changed;
    }

    private boolean blockEntityCandidate(String state) {
        if (state == null) {
            return false;
        }
        Boolean cached = blockEntityStates.get(state);
        if (cached != null) {
            return cached;
        }
        boolean candidate = blockEntityClassifier.test(state);
        if (blockEntityStates.size() < 65536) {
            blockEntityStates.put(state, candidate);
        }
        return candidate;
    }

    private static int resolvePaletteIndex(ReplicatedChunk chunk, StoredSlice slice, String state) {
        if (state == null) {
            return -1;
        }
        Integer existing = chunk.paletteLookup.get(state);
        if (existing != null) {
            return existing.intValue();
        }
        List<String> palette = slice.palette();
        if (palette.size() > 65535) {
            return -1;
        }
        palette.add(state);
        int index = palette.size() - 1;
        chunk.paletteLookup.put(state, index);
        return index;
    }

    private static boolean applyLightDiff(StoredSlice slice, LightDiff diff, SliceChanges changes) {
        int sectionMinY = diff.sectionY() * 16;
        int sectionMaxY = sectionMinY + 15;
        if (sectionMaxY < slice.minY() || sectionMinY >= slice.minY() + slice.sizeY()) {
            return false;
        }
        if (diff.data() != null) {
            return applyFullLight(slice, diff, sectionMinY, changes);
        }
        if (diff.sparseCells() != null && diff.sparseLevels() != null) {
            return applySparseLight(slice, diff, sectionMinY, changes);
        }
        return false;
    }

    private static boolean applyFullLight(StoredSlice slice, LightDiff diff, int sectionMinY, SliceChanges changes) {
        int minY = slice.minY();
        int lyStart = Math.max(0, minY - sectionMinY);
        int lyEnd = Math.min(15, minY + slice.sizeY() - 1 - sectionMinY);
        int lxEnd = Math.min(15, slice.sizeX() - 1);
        int lzEnd = Math.min(15, slice.sizeZ() - 1);
        byte[] source = diff.data();
        boolean sky = diff.lightType() == LightDiff.TYPE_SKYLIGHT;
        boolean changed = false;
        for (int ly = lyStart; ly <= lyEnd; ly++) {
            int yBase = (sectionMinY + ly - minY) * slice.sizeZ();
            int sourceYBase = ly << 8;
            for (int lz = 0; lz <= lzEnd; lz++) {
                int rowBase = (yBase + lz) * slice.sizeX();
                int sourceRow = sourceYBase | (lz << 4);
                for (int lx = 0; lx <= lxEnd; lx++) {
                    int sourceIndex = sourceRow | lx;
                    if ((sourceIndex >> 1) >= source.length) {
                        continue;
                    }
                    int nibble = (sourceIndex & 1) == 0 ? (source[sourceIndex >> 1] & 0x0F) : ((source[sourceIndex >> 1] >> 4) & 0x0F);
                    if (applyLightCell(slice, rowBase + lx, sky, nibble)) {
                        changes.cell(slice.minX() + lx, sectionMinY + ly, slice.minZ() + lz);
                        changed = true;
                    }
                }
            }
        }
        return changed;
    }

    private static boolean applySparseLight(StoredSlice slice, LightDiff diff, int sectionMinY, SliceChanges changes) {
        int minY = slice.minY();
        int maxYExclusive = minY + slice.sizeY();
        int[] cells = diff.sparseCells();
        byte[] levels = diff.sparseLevels();
        boolean sky = diff.lightType() == LightDiff.TYPE_SKYLIGHT;
        boolean changed = false;
        for (int i = 0; i < cells.length; i++) {
            int cell = cells[i];
            int lx = cell & 0xF;
            int lz = (cell >> 4) & 0xF;
            int ly = (cell >> 8) & 0xF;
            int worldY = sectionMinY + ly;
            if (worldY < minY || worldY >= maxYExclusive || lx >= slice.sizeX() || lz >= slice.sizeZ()) {
                continue;
            }
            if ((i >> 1) >= levels.length) {
                continue;
            }
            int nibble = (i & 1) == 0 ? (levels[i >> 1] & 0x0F) : ((levels[i >> 1] >> 4) & 0x0F);
            int cellIndex = ((worldY - minY) * slice.sizeZ() + lz) * slice.sizeX() + lx;
            if (applyLightCell(slice, cellIndex, sky, nibble)) {
                changes.cell(slice.minX() + lx, worldY, slice.minZ() + lz);
                changed = true;
            }
        }
        return changed;
    }

    private static boolean applyLightCell(StoredSlice slice, int cellIndex, boolean sky, int nibble) {
        int existing = slice.lightAt(cellIndex);
        int next = sky ? ((nibble & 0x0F) << 4) | (existing & 0x0F) : (existing & 0xF0) | (nibble & 0x0F);
        return slice.setLight(cellIndex, next);
    }

    public record Options(int diffWindowSize, long resyncTimeoutMillis) {
        public static Options defaults() {
            return new Options(DEFAULT_DIFF_WINDOW_SIZE, DEFAULT_RESYNC_TIMEOUT_MS);
        }
    }
}
