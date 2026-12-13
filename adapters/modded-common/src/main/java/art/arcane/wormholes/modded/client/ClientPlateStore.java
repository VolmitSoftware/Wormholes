package art.arcane.wormholes.modded.client;

import art.arcane.optics.stream.Brick;
import art.arcane.optics.stream.BrickCodec;
import art.arcane.optics.stream.ViewStreamMessage;
import art.arcane.optics.stream.ViewStreamLimits;
import art.arcane.optics.stream.ViewStreamProtocolException;
import art.arcane.optics.stream.PlateHandoff;
import art.arcane.optics.client.ClientSweep;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.world.level.block.state.BlockState;

import java.lang.ref.ReferenceQueue;
import java.lang.ref.SoftReference;
import java.util.List;
import java.util.Objects;

/**
 * Plates are held for as long as the server streams them. Cached bricks are softly reachable, so the collector
 * reclaims the least recently used ones only when the heap is under real pressure.
 */
public final class ClientPlateStore {
    private final ClientPalette palette;
    private final Int2ObjectOpenHashMap<ClientPlate> plates;
    private final Int2ObjectOpenHashMap<PendingPlate> pending;
    private final Long2ObjectOpenHashMap<CachedBrick> brickCache;
    private final ReferenceQueue<Brick> clearedBricks;
    private long plateBytes;
    private long pendingBytes;
    private long cacheBytes;
    private int refusedPlates;
    private int cacheHits;
    private int cacheMisses;
    private int staleMessages;
    private ViewStreamMessage.PlateRefused refusal;

    public ClientPlateStore(ClientPalette palette) {
        this.palette = Objects.requireNonNull(palette, "palette");
        this.plates = new Int2ObjectOpenHashMap<>();
        this.pending = new Int2ObjectOpenHashMap<>();
        this.brickCache = new Long2ObjectOpenHashMap<>(1024);
        this.clearedBricks = new ReferenceQueue<>();
    }

    public ViewStreamMessage.BrickMiss.Plate begin(ViewStreamMessage.PlateBegin begin) throws ViewStreamProtocolException {
        if (begin.brickCount() != begin.sections().brickCount()) {
            throw new ViewStreamProtocolException("plate begin of " + begin.brickCount() + " bricks for " + begin.sections().brickCount() + " sections");
        }
        discard(begin.portalKey());
        PendingPlate plate = new PendingPlate(begin);
        if (begin.cells().cells() > ClientSweep.MAX_BOUNDS_CELLS) {
            refuse(begin.portalKey(), begin.plateRevision());
            return null;
        }
        reserve(plate, ClientPlate.sweepBytes(begin.cells()) + (long) begin.brickCount() * ClientPlate.BRICK_OVERHEAD_BYTES);
        pending.put(begin.portalKey(), plate);
        if (!begin.hasHashes()) {
            return null;
        }
        expungeCleared();
        long[] hashes = begin.brickHashes();
        boolean[] missed = new boolean[hashes.length];
        for (int index = 0; index < hashes.length; index++) {
            CachedBrick entry = brickCache.get(hashes[index]);
            Brick cached = entry == null ? null : entry.get();
            if (cached == null) {
                missed[index] = true;
                cacheMisses++;
                continue;
            }
            plate.bricks[index] = cached.withIndex(index);
            plate.received[index] = true;
            cacheHits++;
        }
        return new ViewStreamMessage.BrickMiss.Plate(begin.portalKey(), begin.plateRevision(),
            ViewStreamMessage.BrickMiss.Plate.bitsetFor(hashes.length, missed));
    }

    public int bricks(ViewStreamMessage.PlateBricks message) throws ViewStreamProtocolException {
        PendingPlate plate = pending.get(message.portalKey());
        if (plate == null || plate.revision != message.plateRevision()) {
            staleMessages++;
            return 0;
        }
        List<Brick> bricks = message.bricks();
        for (int index = 0; index < bricks.size(); index++) {
            Brick brick = bricks.get(index);
            int brickIndex = brick.brickIndex();
            if (brickIndex < 0 || brickIndex >= plate.bricks.length) {
                throw new ViewStreamProtocolException("brick " + brickIndex + " outside a plate of " + plate.bricks.length);
            }
            Brick stored = brick.isEmpty() ? null : brick;
            reserve(plate, stored == null ? 0L : ClientPlate.brickBytes(stored) - ClientPlate.BRICK_OVERHEAD_BYTES);
            plate.bricks[brickIndex] = stored;
            plate.received[brickIndex] = true;
        }
        return bricks.size();
    }

    public ClientPlate end(ViewStreamMessage.PlateEnd message) {
        PendingPlate plate = pending.get(message.portalKey());
        if (plate == null || plate.revision != message.plateRevision()) {
            staleMessages++;
            return null;
        }
        discard(message.portalKey());
        ClientPlate built = ClientPlate.fromBricks(plate.portalKey, plate.revision, plate.begin.sections(), plate.begin.cells(),
            plate.begin.backingState(), plate.bricks);
        commit(built);
        if (plate.begin.hasHashes()) {
            remember(plate.begin.brickHashes(), plate.bricks);
        }
        return built;
    }

    public ClientPlate patch(ViewStreamMessage.PlatePatch message, IntArrayList touchedBricks) throws ViewStreamProtocolException {
        ClientPlate current = plates.get(message.portalKey());
        if (current == null || current.zeroCopy() || current.revision() != message.fromRevision()) {
            staleMessages++;
            return null;
        }
        Brick[] bricks = current.bricksCopy();
        List<ViewStreamMessage.PatchOp> ops = message.ops();
        for (int index = 0; index < ops.size(); index++) {
            ViewStreamMessage.PatchOp op = ops.get(index);
            int brickIndex = op.brickIndex();
            if (brickIndex < 0 || brickIndex >= bricks.length) {
                throw new ViewStreamProtocolException("patch brick " + brickIndex + " outside a plate of " + bricks.length);
            }
            switch (op) {
                case ViewStreamMessage.FullOp full -> bricks[brickIndex] = full.brick().isEmpty() ? null : full.brick();
                case ViewStreamMessage.SparseOp sparse -> bricks[brickIndex] = sparse(bricks[brickIndex], brickIndex, sparse);
                case ViewStreamMessage.ClearOp clear -> bricks[brickIndex] = null;
            }
            touchedBricks.add(brickIndex);
        }
        ClientPlate built = ClientPlate.fromBricks(current.portalKey(), message.toRevision(), current.sections(), current.cells(),
            current.backingState(), bricks);
        commit(built);
        return built;
    }

    public ClientPlate handle(ViewStreamMessage.PlateHandle message, PlateHandoff<BlockState> handoff) {
        if (handoff == null || handoff.portalKey() != message.portalKey() || handoff.plateRevision() != message.plateRevision()) {
            staleMessages++;
            return null;
        }
        discard(message.portalKey());
        if (handoff.plate().box().cells() > ClientSweep.MAX_BOUNDS_CELLS) {
            refuse(message.portalKey(), message.plateRevision());
            return null;
        }
        ClientPlate built;
        try {
            built = ClientPlate.fromHandoff(handoff, palette);
        } catch (IllegalArgumentException unrepresentable) {
            refuse(message.portalKey(), message.plateRevision());
            return null;
        }
        commit(built);
        return built;
    }

    public ClientPlate plate(int portalKey) {
        return plates.get(portalKey);
    }

    public boolean pending(int portalKey) {
        return pending.containsKey(portalKey);
    }

    public ClientPlate drop(int portalKey) {
        discard(portalKey);
        ClientPlate removed = plates.remove(portalKey);
        if (removed != null) {
            plateBytes -= removed.bytes();
        }
        return removed;
    }

    public void clear() {
        plates.clear();
        pending.clear();
        brickCache.clear();
        plateBytes = 0L;
        pendingBytes = 0L;
        cacheBytes = 0L;
        refusal = null;
    }

    public ViewStreamMessage.PlateRefused takeRefusal() {
        ViewStreamMessage.PlateRefused taken = refusal;
        refusal = null;
        return taken;
    }

    public int size() {
        return plates.size();
    }

    public long plateBytes() {
        return plateBytes;
    }

    public long pendingBytes() {
        return pendingBytes;
    }

    public long cacheBytes() {
        return cacheBytes;
    }

    public long bytes() {
        return plateBytes + pendingBytes + cacheBytes;
    }

    public int plateMb() {
        return (int) Math.min(65535L, (bytes() + (1024L * 1024L) - 1L) / (1024L * 1024L));
    }

    public int refusedPlates() {
        return refusedPlates;
    }

    public int cacheHits() {
        return cacheHits;
    }

    public int cacheMisses() {
        return cacheMisses;
    }

    public int staleMessages() {
        return staleMessages;
    }

    public int cachedBricks() {
        expungeCleared();
        return brickCache.size();
    }

    private void reserve(PendingPlate plate, long size) {
        plate.bytes += size;
        pendingBytes += size;
    }

    private void discard(int portalKey) {
        PendingPlate removed = pending.remove(portalKey);
        if (removed != null) {
            pendingBytes -= removed.bytes;
        }
    }

    private void refuse(int portalKey, int revision) {
        refusedPlates++;
        refusal = new ViewStreamMessage.PlateRefused(portalKey, revision);
    }

    private void commit(ClientPlate built) {
        ClientPlate previous = plates.put(built.portalKey(), built);
        plateBytes += built.bytes() - (previous == null ? 0L : previous.bytes());
    }

    private void remember(long[] hashes, Brick[] bricks) {
        expungeCleared();
        for (int index = 0; index < hashes.length; index++) {
            Brick brick = bricks[index];
            if (brick == null) {
                continue;
            }
            CachedBrick previous = brickCache.get(hashes[index]);
            if (previous != null) {
                if (previous.get() != null) {
                    continue;
                }
                brickCache.remove(hashes[index]);
                cacheBytes -= previous.bytes;
            }
            CachedBrick entry = new CachedBrick(hashes[index], brick.stripped().withLight(brick.blockLight(), brick.skyLight())
                .withBlockEntities(brick.blockEntities()), ClientPlate.brickBytes(brick), clearedBricks);
            brickCache.put(entry.hash, entry);
            cacheBytes += entry.bytes;
        }
    }

    private void expungeCleared() {
        for (CachedBrick cleared = (CachedBrick) clearedBricks.poll(); cleared != null; cleared = (CachedBrick) clearedBricks.poll()) {
            if (brickCache.get(cleared.hash) == cleared) {
                brickCache.remove(cleared.hash);
                cacheBytes -= cleared.bytes;
            }
        }
    }

    private static Brick sparse(Brick current, int brickIndex, ViewStreamMessage.SparseOp op) throws ViewStreamProtocolException {
        int[] cells = current == null ? new int[ViewStreamLimits.BRICK_CELLS] : BrickCodec.unpack(current);
        int[] cellIndices = op.cellIndices();
        int[] paletteIds = op.paletteIds();
        for (int index = 0; index < cellIndices.length; index++) {
            int cellIndex = cellIndices[index];
            if (cellIndex < 0 || cellIndex >= ViewStreamLimits.BRICK_CELLS) {
                throw new ViewStreamProtocolException("sparse patch cell " + cellIndex + " outside the brick");
            }
            cells[cellIndex] = paletteIds[index];
        }
        Brick packed = BrickCodec.pack(brickIndex, cells);
        if (packed.isEmpty()) {
            return null;
        }
        if (current == null) {
            return packed;
        }
        return packed.withLight(current.blockLight(), current.skyLight()).withBlockEntities(current.blockEntities());
    }

    private static final class CachedBrick extends SoftReference<Brick> {
        private final long hash;
        private final long bytes;

        private CachedBrick(long hash, Brick brick, long bytes, ReferenceQueue<Brick> queue) {
            super(brick, queue);
            this.hash = hash;
            this.bytes = bytes;
        }
    }

    private static final class PendingPlate {
        private final ViewStreamMessage.PlateBegin begin;
        private final int portalKey;
        private final int revision;
        private final Brick[] bricks;
        private final boolean[] received;
        private long bytes;

        private PendingPlate(ViewStreamMessage.PlateBegin begin) {
            this.begin = begin;
            this.portalKey = begin.portalKey();
            this.revision = begin.plateRevision();
            this.bricks = new Brick[begin.brickCount()];
            this.received = new boolean[begin.brickCount()];
        }
    }
}
