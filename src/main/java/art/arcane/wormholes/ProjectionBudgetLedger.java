package art.arcane.wormholes;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

import org.bukkit.entity.Player;

import art.arcane.wormholes.portal.ILocalPortal;

final class ProjectionBudgetLedger {
    private static final long DIAGNOSTIC_INTERVAL_MS = 5_000L;
    private static final long OBSERVER_COST_DECAY_DIVISOR = 64L;

    private final Map<UUID, ObserverCost> observerCosts = new ConcurrentHashMap<UUID, ObserverCost>();
    private final LongSupplier nanoTime;
    private final AtomicInteger lastInterestedObservers = new AtomicInteger();
    private final AtomicInteger lastObserverCandidates = new AtomicInteger();
    private final AtomicInteger lastNewObserverScans = new AtomicInteger();
    private final AtomicInteger lastScheduledProjectors = new AtomicInteger();
    private final AtomicInteger lastDeferredProjectors = new AtomicInteger();
    private long lastDiagnostic;
    private final AtomicLong blockSequence = new AtomicLong();
    private final AdmissionCursor refresh = new AdmissionCursor();
    private final AdmissionCursor maintenance = new AdmissionCursor();

    private static final class AdmissionCursor {
        int priority;
        int discovery;
        long rounds;
    }

    ProjectionBudgetLedger() {
        this(System::nanoTime);
    }

    ProjectionBudgetLedger(LongSupplier nanoTime) {
        this.nanoTime = nanoTime;
        this.lastDiagnostic = 0L;
    }

    FrameBudget beginFrame(int maxFrameMicros) {
        lastInterestedObservers.set(0);
        lastObserverCandidates.set(0);
        lastNewObserverScans.set(0);
        lastScheduledProjectors.set(0);
        lastDeferredProjectors.set(0);
        return new FrameBudget(Math.max(0L, maxFrameMicros) * 1_000L);
    }

    void forgetObserver(UUID observerId) {
        observerCosts.remove(observerId);
    }

    void clearObserverCosts() {
        observerCosts.clear();
    }

    void recordInterested() {
        lastInterestedObservers.incrementAndGet();
    }

    void recordScheduled(int count) {
        lastScheduledProjectors.addAndGet(count);
    }

    void recordDeferred(int count) {
        lastDeferredProjectors.addAndGet(count);
    }

    static int claim(AtomicInteger remaining, int requested) {
        while (requested > 0) {
            int available = remaining.get();
            if (available <= 0) {
                return 0;
            }
            int claimed = Math.min(available, requested);
            if (remaining.compareAndSet(available, available - claimed)) {
                return claimed;
            }
        }
        return 0;
    }

    List<Player> selectObserverCandidates(List<Player> onlinePlayers,
                                          Set<UUID> priorityObserverIds,
                                          Set<UUID> unavailableObserverIds,
                                          boolean refreshBlocks,
                                          int maxAdmissions,
                                          boolean discoveryEnabled) {
        if (onlinePlayers.isEmpty() || maxAdmissions <= 0) {
            lastObserverCandidates.set(0);
            lastNewObserverScans.set(0);
            return List.of();
        }
        Set<UUID> priorities = priorityObserverIds == null ? Set.of() : priorityObserverIds;
        Set<UUID> unavailable = unavailableObserverIds == null ? Set.of() : unavailableObserverIds;
        List<Player> priority = new ArrayList<Player>();
        List<Player> discovery = new ArrayList<Player>();
        Set<UUID> included = new HashSet<UUID>(onlinePlayers.size());
        for (Player player : onlinePlayers) {
            UUID playerId = player.getUniqueId();
            if (unavailable.contains(playerId) || !included.add(playerId)) {
                continue;
            }
            if (priorities.contains(playerId)) {
                priority.add(player);
            } else if (discoveryEnabled) {
                discovery.add(player);
            }
        }
        int capacity = Math.min(maxAdmissions, priority.size() + discovery.size());
        if (capacity <= 0) {
            lastObserverCandidates.set(0);
            lastNewObserverScans.set(0);
            return List.of();
        }

        // A refresh every other tick must not always select the same half of a crowd.
        AdmissionCursor cursor = refreshBlocks ? refresh : maintenance;
        int priorityTarget = priorityAdmissionTarget(capacity, !priority.isEmpty(), !discovery.isEmpty(), ++cursor.rounds);
        int discoveryTarget = capacity - priorityTarget;
        List<Player> candidates = new ArrayList<Player>(capacity);
        int selectedPriority = appendRoundRobin(priority, priorityTarget, cursor.priority, candidates);
        cursor.priority = nextCursor(cursor.priority, selectedPriority, priority.size());
        int selectedDiscovery = appendRoundRobin(discovery, discoveryTarget, cursor.discovery, candidates);
        cursor.discovery = nextCursor(cursor.discovery, selectedDiscovery, discovery.size());

        int remaining = capacity - candidates.size();
        if (remaining > 0) {
            int extraPriority = appendRoundRobin(priority, Math.min(remaining, priority.size() - selectedPriority),
                cursor.priority, candidates);
            cursor.priority = nextCursor(cursor.priority, extraPriority, priority.size());
            selectedPriority += extraPriority;
            remaining -= extraPriority;
        }
        if (remaining > 0) {
            int extraDiscovery = appendRoundRobin(discovery,
                Math.min(remaining, discovery.size() - selectedDiscovery), cursor.discovery, candidates);
            cursor.discovery = nextCursor(cursor.discovery, extraDiscovery, discovery.size());
            selectedDiscovery += extraDiscovery;
        }

        lastNewObserverScans.set(selectedDiscovery);
        lastObserverCandidates.set(candidates.size());
        return candidates;
    }

    // The admission and block budgets can divide the crowd size exactly. Rotating both
    // independently can then permanently exclude the same players. Rank only the admitted
    // batch, using completed work so a time-limited or retired frame keeps its place.
    int[] reserveBlocks(List<Player> candidates, int totalBudget, int perObserver) {
        int count = candidates.size();
        int[] slots = new int[count];
        if (count == 0 || totalBudget <= 0 || perObserver <= 0) {
            return slots;
        }
        if (count > 1) {
            List<Turn> turns = new ArrayList<>(count);
            for (Player player : candidates) {
                ObserverCost cost = observerCosts.get(player.getUniqueId());
                turns.add(new Turn(player, cost == null ? 0L : cost.lastBlock));
            }
            turns.sort(Comparator.comparingLong(Turn::sequence));
            for (int index = 0; index < count; index++) {
                candidates.set(index, turns.get(index).player());
            }
        }
        int fullRounds = Math.min(totalBudget / count, perObserver);
        int extra = fullRounds == perObserver ? 0 : totalBudget % count;
        for (int index = 0; index < count; index++) {
            slots[index] = fullRounds + (index < extra ? 1 : 0);
        }
        return slots;
    }

    private record Turn(Player player, long sequence) {
    }

    static int priorityAdmissionTarget(int capacity, boolean hasPriority, boolean hasDiscovery, long frameTick) {
        if (capacity <= 0 || !hasPriority) {
            return 0;
        }
        if (!hasDiscovery) {
            return capacity;
        }
        if (capacity == 1) {
            return Math.floorMod(frameTick - 1L, 4L) == 3L ? 0 : 1;
        }
        return capacity - Math.max(1, capacity / 4);
    }

    private static <T> int appendRoundRobin(List<T> source, int requested, int cursor, List<T> destination) {
        int selected = Math.min(Math.max(0, requested), source.size());
        if (selected <= 0) {
            return 0;
        }
        int start = Math.floorMod(cursor, source.size());
        for (int offset = 0; offset < selected; offset++) {
            destination.add(source.get((start + offset) % source.size()));
        }
        return selected;
    }

    private static int nextCursor(int cursor, int selected, int size) {
        if (size <= 0 || selected <= 0) {
            return cursor;
        }
        return (Math.floorMod(cursor, size) + selected) % size;
    }

    boolean emitDiagnostics(long tickCount, List<ILocalPortal> active, ProjectionInterestSet interestSet, int governedFrameMicros) {
        long now = System.currentTimeMillis();
        if (now - lastDiagnostic < DIAGNOSTIC_INTERVAL_MS) {
            return false;
        }
        lastDiagnostic = now;

        int totalPortals = Wormholes.portalManager.getLocalPortals().size();
        ProjectionInterestSet.Census census = interestSet.census();

        Wormholes.v("[ProjectionManager] tick=" + tickCount + " totalPortals=" + totalPortals
                + " activeProjectingPortals=" + active.size() + " observers=" + census.observers() + " renderedBlocks=" + census.renderedBlocks()
                + " candidates=" + lastObserverCandidates.get() + " newScans=" + lastNewObserverScans.get()
                + " interested=" + lastInterestedObservers.get() + " scheduled=" + lastScheduledProjectors.get() + " deferred=" + lastDeferredProjectors.get()
                + " governedFrameMicros=" + governedFrameMicros);

        if (active.isEmpty() && totalPortals > 0) {
            for (ILocalPortal portal : Wormholes.portalManager.getLocalPortals()) {
                Wormholes.v("[ProjectionManager]   inactive portal: " + describePortal(portal));
            }
        }
        return true;
    }

    private static String describePortal(ILocalPortal portal) {
        StringBuilder sb = new StringBuilder();
        sb.append(portal.getName())
                .append(" type=").append(portal.getType())
                .append(" supportsProjections=").append(portal.supportsProjections())
                .append(" isOpen=").append(portal.isOpen())
                .append(" hasTunnel=").append(portal.hasTunnel())
                .append(" center=").append(ProjectionManager.formatLoc(portal.getCenter()))
                .append(" direction=").append(portal.getDirection())
                .append(" projecting=").append(portal.isProjecting())
                .append(" mode=").append(portal.getProjectionMode())
                .append(" mirror=").append(portal.isMirrorMode());
        return sb.toString();
    }

    final class FrameBudget {
        private final long limitNanos;
        private final Map<Thread, ExecutionBudget> executionBudgets = new ConcurrentHashMap<Thread, ExecutionBudget>();

        private FrameBudget(long limitNanos) {
            this.limitNanos = limitNanos;
        }

        ObserverFrame beginObserver(UUID observerId) {
            return new ObserverFrame(observerId, this);
        }
    }

    final class ObserverFrame implements AutoCloseable {
        private final UUID observerId;
        private final ObserverCost cost;
        private final ExecutionBudget execution;
        private final boolean admitsBlocks;
        private final long startedNanos;
        private final long deadlineNanos;
        private UUID firstViewPortal;
        private UUID stationaryPortal;
        private final long spareNanos;
        private boolean renderedBlocks;
        private boolean closed;

        private ObserverFrame(UUID observerId, FrameBudget frameBudget) {
            this.observerId = observerId;
            this.cost = observerCosts.computeIfAbsent(observerId, ignored -> new ObserverCost());
            this.execution = frameBudget.executionBudgets.computeIfAbsent(Thread.currentThread(), ignored -> new ExecutionBudget());
            long estimate = cost.peakNanos > 0L ? cost.peakNanos : frameBudget.limitNanos;
            this.admitsBlocks = frameBudget.limitNanos == 0L || !execution.startedBlocks
                || estimate <= Math.max(0L, frameBudget.limitNanos - execution.spentNanos);
            this.startedNanos = nanoTime.getAsLong();
            long remainingNanos = Math.max(0L, frameBudget.limitNanos - execution.spentNanos);
            this.spareNanos = remainingNanos;
            this.deadlineNanos = frameBudget.limitNanos == 0L || startedNanos > Long.MAX_VALUE - remainingNanos
                ? Long.MAX_VALUE : startedNanos + remainingNanos;
        }

        boolean admitsBlocks() {
            return admitsBlocks;
        }

        // A whole crowd may arrive at one portal together. Use only the current
        // thread's completed first views of that portal in this frame as estimates.
        // Leave room for a second scan of the largest cost if the next eye differs.
        boolean admitsSinglePortal(UUID portal) {
            if (cost.peakNanos > 0L || portal == null) {
                return admitsBlocks;
            }
            firstViewPortal = portal;
            return admitsBlocks || (portal.equals(execution.firstViewPortal)
                && execution.firstViewPeak > 0L && execution.firstViewPeak <= spareNanos / 2L);
        }

        // A completed projection can be orders of magnitude cheaper to maintain
        // than to open. Time it independently, retaining the original estimate
        // for a moving eye, a pending scan or a different portal.
        boolean admitsStationaryPortal(UUID portal) {
            stationaryPortal = portal;
            if (portal.equals(cost.stationaryPortal) && cost.stationaryPeak > 0L) {
                return !execution.startedBlocks || deadlineNanos == Long.MAX_VALUE || cost.stationaryPeak <= spareNanos;
            }
            return admitsBlocks || (portal.equals(execution.stationaryPortal)
                && execution.stationaryPeak > 0L && execution.stationaryPeak <= spareNanos / 2L);
        }

        long deadlineNanos() {
            return deadlineNanos;
        }

        void recordBlockWork() {
            renderedBlocks = true;
            execution.startedBlocks = true;
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            long elapsedNanos = Math.max(0L, nanoTime.getAsLong() - startedNanos);
            execution.spentNanos += Math.min(elapsedNanos, Long.MAX_VALUE - execution.spentNanos);
            if (renderedBlocks && observerCosts.get(observerId) == cost) {
                if (firstViewPortal != null) {
                    if (!firstViewPortal.equals(execution.firstViewPortal)) {
                        execution.firstViewPortal = firstViewPortal;
                        execution.firstViewPeak = 0L;
                    }
                    execution.firstViewPeak = Math.max(execution.firstViewPeak, elapsedNanos);
                }
                cost.lastBlock = blockSequence.incrementAndGet();
                if (stationaryPortal != null) {
                    if (!stationaryPortal.equals(execution.stationaryPortal)) {
                        execution.stationaryPortal = stationaryPortal;
                        execution.stationaryPeak = 0L;
                    }
                    execution.stationaryPeak = Math.max(execution.stationaryPeak, elapsedNanos);
                    long previous = stationaryPortal.equals(cost.stationaryPortal) ? cost.stationaryPeak : 0L;
                    cost.stationaryPeak = peak(previous, elapsedNanos);
                    cost.stationaryPortal = stationaryPortal;
                } else {
                    cost.peakNanos = peak(cost.peakNanos, elapsedNanos);
                    cost.stationaryPortal = null;
                }
            }
        }
    }

    private static long peak(long previous, long measured) {
        return Math.max(measured, previous - previous / OBSERVER_COST_DECAY_DIVISOR);
    }

    private static final class ObserverCost {
        private volatile UUID stationaryPortal;
        private volatile long stationaryPeak;
        private volatile long peakNanos;
        private volatile long lastBlock;
    }

    private static final class ExecutionBudget {
        private UUID stationaryPortal;
        private long stationaryPeak;
        private UUID firstViewPortal;
        private long firstViewPeak;
        private long spentNanos;
        private boolean startedBlocks;
    }
}
