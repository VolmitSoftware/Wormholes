package art.arcane.wormholes.render.clientview;

import art.arcane.wormholes.chunk.BukkitChunkLeaseProvider;
import art.arcane.optics.plate.ChunkLease;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.stream.EnvironmentState;
import art.arcane.optics.frame.OpticTransform;
import art.arcane.wormholes.platform.BukkitRegionTaskProvider;
import art.arcane.wormholes.platform.WormholesPlatform;
import org.bukkit.World;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import java.util.logging.Logger;

final class BukkitEnvironmentCapture implements AutoCloseable {
    static final long RETRY_FIRST_TICKS = 20L;
    static final long RETRY_MAX_TICKS = 200L;
    static final long IDLE_TICKS = 40L;
    private static final long RETRY_UNSCHEDULED = -1L;
    private static final long REPORT_INTERVAL_MILLIS = 60_000L;

    private static final Logger LOGGER = Logger.getLogger("Wormholes");

    private final Map<Key, State> states = new HashMap<>();
    private final AtomicLong unreported = new AtomicLong();
    private final AtomicLong nextReport = new AtomicLong();
    private long nextPrune;
    private boolean closed;

    synchronized EnvironmentState capture(Request request) {
        if (closed) {
            return null;
        }
        if (request.tick() >= nextPrune) {
            states.values().removeIf(state -> {
                if (request.tick() - state.touched <= 200L) {
                    return false;
                }
                state.close();
                return true;
            });
            nextPrune = request.tick() + 100L;
        }
        Key key = new Key(request.observer(), request.parent(), request.portal());
        State state = states.get(key);
        if (state == null || !state.matches(request)) {
            EnvironmentState carried = null;
            if (state != null) {
                carried = state.sameDestination(request) ? state.snapshot : null;
                state.close();
            }
            state = new State(request);
            state.snapshot = carried;
            states.put(key, state);
        }
        state.touched = request.tick();
        synchronized (state) {
            if (!state.unavailable && state.pending == null) {
                start(request, state);
            }
            return state.snapshot;
        }
    }

    /**
     * Whether the view has no environment to draw with: a failed capture with no earlier snapshot. A failed capture
     * that has one keeps serving it. The caller's poll drives the retries either way. A failure because the destination
     * chunk was not loaded is retried on the first poll that finds it loaded. Any other failure, or a chunk that stays
     * unloaded, is retried {@value #RETRY_FIRST_TICKS} ticks after the poll that first sees it, doubling per consecutive
     * failure up to {@value #RETRY_MAX_TICKS} ticks. A poll after more than {@value #IDLE_TICKS} quiet ticks, a view
     * coming back into interest, retries at once. One capture is in flight per view; a retry on a loaded chunk this
     * thread's region owns samples on this tick.
     */
    synchronized boolean unavailable(UUID observer, UUID parent, UUID portal, long tick) {
        State state = states.get(new Key(observer, parent, portal));
        if (state == null) {
            return false;
        }
        synchronized (state) {
            if (!state.unavailable) {
                return false;
            }
            boolean returned = tick - state.touched > IDLE_TICKS;
            state.touched = tick;
            if (state.pending != null) {
                return state.snapshot == null;
            }
            boolean loaded = state.world.isChunkLoaded(state.chunkX, state.chunkZ);
            if (state.retryAt == RETRY_UNSCHEDULED) {
                state.retryAt = tick + Math.min(RETRY_MAX_TICKS, RETRY_FIRST_TICKS << Math.min(state.failures - 1, 16));
            }
            if (returned || loaded && state.awaitingLoad || tick >= state.retryAt) {
                if (loaded && WormholesPlatform.isOwnedByCurrentRegion(state.world, state.chunkX, state.chunkZ)) {
                    sampleNow(state);
                } else {
                    start(state.request, state);
                }
            }
            return state.unavailable && state.snapshot == null;
        }
    }

    synchronized void removeObserver(UUID observer) {
        states.entrySet().removeIf(entry -> {
            if (!entry.getKey().observer().equals(observer)) {
                return false;
            }
            entry.getValue().close();
            return true;
        });
    }

    @Override
    public synchronized void close() {
        closed = true;
        states.values().forEach(State::close);
        states.clear();
    }

    private void start(Request request, State state) {
        CompletableFuture<EnvironmentState> pending = new CompletableFuture<>();
        state.pending = pending;
        state.awaitingLoad = true;
        ChunkLease lease;
        try {
            lease = BukkitChunkLeaseProvider.registry().retain(request.world(), request.world().getUID(),
                state.chunkX, state.chunkZ);
        } catch (RuntimeException failure) {
            state.pending = null;
            state.awaitingLoad = false;
            fail(request, state, failure);
            return;
        }
        pending.whenComplete((value, failure) -> finish(request, state, pending, lease, value, failure));
        try {
            lease.ready().whenComplete((ready, failure) -> {
                if (failure != null) {
                    pending.completeExceptionally(failure);
                } else if (!Boolean.TRUE.equals(ready)) {
                    pending.completeExceptionally(new IllegalStateException("Destination environment chunk lease was unavailable"));
                } else {
                    state.awaitingLoad = false;
                    dispatch(request, state, pending);
                }
            });
        } catch (RuntimeException failure) {
            pending.completeExceptionally(failure);
        }
    }

    private void dispatch(Request request, State state, CompletableFuture<EnvironmentState> pending) {
        if (pending.isDone()) {
            return;
        }
        try {
            if (WormholesPlatform.isOwnedByCurrentRegion(request.world(), state.chunkX, state.chunkZ)) {
                sample(request, state, pending);
            } else if (!BukkitRegionTaskProvider.run(request.world(), state.chunkX, state.chunkZ, () -> sample(request, state, pending),
                () -> pending.completeExceptionally(new IllegalStateException("Destination environment region task was retired")), 0L)) {
                pending.completeExceptionally(new IllegalStateException("Destination environment region task was rejected"));
            }
        } catch (RuntimeException failure) {
            pending.completeExceptionally(failure);
        }
    }

    private void sample(Request request, State state, CompletableFuture<EnvironmentState> pending) {
        synchronized (state) {
            if (pending.isDone()) {
                return;
            }
            try {
                if (!WormholesPlatform.isOwnedByCurrentRegion(request.world(), state.chunkX, state.chunkZ)) {
                    throw new IllegalStateException("Destination environment capture requires the owning region");
                }
                if (!request.world().isChunkLoaded(state.chunkX, state.chunkZ)) {
                    state.awaitingLoad = true;
                    throw new IllegalStateException("Destination environment chunk unloaded before capture");
                }
                pending.complete(BukkitPortalEnvironment.capture(request.world(), request.eye(), request.transform()));
            } catch (RuntimeException failure) {
                pending.completeExceptionally(failure);
            }
        }
    }

    private void sampleNow(State state) {
        state.awaitingLoad = false;
        try {
            Request request = state.request;
            state.snapshot = BukkitPortalEnvironment.capture(request.world(), request.eye(), request.transform());
            state.unavailable = false;
            state.failures = 0;
        } catch (RuntimeException failure) {
            fail(state.request, state, failure);
        }
    }

    private void finish(Request request, State state, CompletableFuture<EnvironmentState> pending, ChunkLease lease,
                        EnvironmentState value, Throwable failure) {
        synchronized (state) {
            if (state.pending == pending) {
                state.pending = null;
                if (failure == null) {
                    state.snapshot = value;
                    state.unavailable = false;
                    state.failures = 0;
                } else if (!(failure instanceof CancellationException)) {
                    fail(request, state, failure);
                }
            }
            lease.close();
        }
    }

    private void fail(Request request, State state, Throwable failure) {
        state.unavailable = true;
        state.failures++;
        state.retryAt = RETRY_UNSCHEDULED;
        unreported.incrementAndGet();
        long now = System.currentTimeMillis();
        long due = nextReport.get();
        if (now >= due && nextReport.compareAndSet(due, now + REPORT_INTERVAL_MILLIS)) {
            LOGGER.log(Level.WARNING, "Could not capture native destination environment for portal " + request.portal() + " ("
                + unreported.getAndSet(0L) + " failed captures since the last report)", failure);
        }
    }

    record Request(UUID observer, UUID parent, UUID portal, World world, Vec3d eye,
                   OpticTransform transform, long tick) {
    }

    private record Key(UUID observer, UUID parent, UUID portal) {
    }

    private static final class State {
        private final World world;
        private final OpticTransform transform;
        private final int chunkX;
        private final int chunkZ;
        private CompletableFuture<EnvironmentState> pending;
        private EnvironmentState snapshot;
        private final Request request;
        private volatile boolean unavailable;
        private volatile boolean awaitingLoad;
        private int failures;
        private long retryAt = RETRY_UNSCHEDULED;
        private long touched;

        private State(Request request) {
            this.request = request;
            world = request.world();
            transform = request.transform();
            chunkX = request.eye().blockX() >> 4;
            chunkZ = request.eye().blockZ() >> 4;
        }

        private boolean sameDestination(Request request) {
            return world == request.world() && transform.equals(request.transform());
        }

        private boolean matches(Request request) {
            return world == request.world() && transform.equals(request.transform())
                && chunkX == (request.eye().blockX() >> 4) && chunkZ == (request.eye().blockZ() >> 4);
        }

        private synchronized void close() {
            if (pending != null) {
                pending.cancel(false);
            }
            snapshot = null;
        }
    }
}
