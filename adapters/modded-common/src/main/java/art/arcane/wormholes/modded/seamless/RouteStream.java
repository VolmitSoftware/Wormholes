package art.arcane.wormholes.modded.seamless;

import art.arcane.wormholes.network.client.TravelMessage;
import it.unimi.dsi.fastutil.longs.Long2IntMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2LongMap;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.objects.ObjectIterator;

import java.util.BitSet;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.LongFunction;
import java.util.function.LongPredicate;

public final class RouteStream {
    public static final int FORGET_HYSTERESIS_TICKS = 52;

    private final Long2IntOpenHashMap delivered = new Long2IntOpenHashMap();
    private final LongOpenHashSet dirty = new LongOpenHashSet();
    private final LongOpenHashSet live = new LongOpenHashSet();
    private final LongOpenHashSet failed = new LongOpenHashSet();
    private final Long2LongOpenHashMap leaving = new Long2LongOpenHashMap();
    private final Long2ObjectOpenHashMap<CompletableFuture<?>> lightWaits = new Long2ObjectOpenHashMap<>();
    private final Long2ObjectOpenHashMap<LightSections> light = new Long2ObjectOpenHashMap<>();
    private RouteWindow window;
    private RouteWindow retained;
    private int hint = TravelMessage.MAX_CHUNKS_PER_TICK_HINT;
    private long version;
    private int firstUnsent;
    private long deliveryTick = Long.MIN_VALUE;
    private int deliveries;

    public RouteStream(RouteWindow window) {
        this.window = Objects.requireNonNull(window, "window");
        this.retained = window;
    }

    /** The columns sent for the first time: the route's window, which narrows as the player moves away from the portal. */
    public RouteWindow window() {
        return window;
    }

    /**
     * The columns the client keeps once delivered: the window at the player's full view radius. A narrower window stops
     * new columns, never removes delivered ones inside this; delivered columns stay current while they are kept.
     */
    public RouteWindow retained() {
        return retained;
    }

    public void window(RouteWindow next, RouteWindow keep, long tick) {
        if (next.centerX() != keep.centerX() || next.centerZ() != keep.centerZ() || next.radius() > keep.radius()) {
            throw new IllegalArgumentException("Route window " + next.radius() + " is not inside its retained window " + keep.radius());
        }
        firstUnsent = 0;
        window = next;
        retained = keep;
        failed.removeIf((long key) -> !keep.contains(key));
        lightWaits.keySet().removeIf((long key) -> !keep.contains(key));
        light.keySet().removeIf((long key) -> !keep.contains(key));
        for (Long2IntMap.Entry entry : delivered.long2IntEntrySet()) {
            long key = entry.getLongKey();
            if (keep.contains(key)) {
                leaving.remove(key);
            } else if (!leaving.containsKey(key)) {
                leaving.put(key, tick);
            }
        }
    }

    public void ack(int chunksPerTickHint) {
        hint = Math.clamp(chunksPerTickHint, 1, TravelMessage.MAX_CHUNKS_PER_TICK_HINT);
    }

    public int chunkBudget(int configured) {
        return Math.max(1, Math.min(configured, hint));
    }

    int remaining(long tick, int chunks) {
        if (tick != deliveryTick) {
            deliveryTick = tick;
            deliveries = 0;
        }
        return Math.min(chunks, hint - deliveries);
    }

    void attempted() {
        deliveries++;
    }

    public boolean needs(long key) {
        if (failed.contains(key)) {
            return false;
        }
        return delivered.containsKey(key) ? dirty.contains(key) && retained.contains(key) : window.contains(key);
    }

    public boolean delivered(long key) {
        return delivered.containsKey(key) && !dirty.contains(key);
    }

    /** A queued refresh does not remove the client's column. Handover refreshes it in place
     * after server-side collision checks. Failed sends and columns leaving the view are ineligible. */
    public boolean canHandOver(long key) {
        return present(key) && !failed.contains(key) && window.contains(key);
    }

    public boolean present(long key) {
        return delivered.containsKey(key);
    }

    public int revision(long key) {
        return delivered.getOrDefault(key, 0);
    }

    public long version() {
        return version;
    }

    public boolean lightSettled(long key, LongFunction<CompletableFuture<?>> pendingLight) {
        return lightSettled(key, false, pendingLight);
    }

    boolean lightSettled(long key, boolean vanillaReady, LongFunction<CompletableFuture<?>> pendingLight) {
        CompletableFuture<?> wait = lightWaits.get(key);
        if (wait == null) {
            if (vanillaReady) {
                return true;
            }
            wait = pendingLight.apply(key);
            if (wait.isDone()) {
                return true;
            }
            lightWaits.put(key, wait);
            return false;
        }
        if (!wait.isDone()) {
            return false;
        }
        lightWaits.remove(key);
        return true;
    }

    public int markDelivered(long key) {
        version++;
        int revision = delivered.getOrDefault(key, 0) + 1;
        delivered.put(key, revision);
        dirty.remove(key);
        failed.remove(key);
        light.remove(key);
        if (retained.contains(key)) {
            leaving.remove(key);
        }
        return revision;
    }

    public void adopt(long key, long tick) {
        if (!delivered.containsKey(key)) {
            delivered.put(key, 1);
            version++;
        }
        if (!retained.contains(key) && !leaving.containsKey(key)) {
            leaving.put(key, tick);
        }
    }

    public void failed(long key) {
        failed.add(key);
        live.remove(key);
        light.remove(key);
        version++;
    }

    public boolean changed(long key) {
        live.remove(key);
        if (failed.remove(key)) {
            firstUnsent = 0;
        }
        light.remove(key);
        if (!delivered.containsKey(key) || !dirty.add(key)) {
            return false;
        }
        version++;
        return true;
    }

    /**
     * A light section of a column changed. The server relays light only for the chunks it ticks, which reach the route
     * through the chunk holder's own broadcast; a delivered column it does not tick gets the changed sections relayed
     * alone, its blocks being current. A column still to be sent carries its light with it.
     */
    public void lightChanged(long key, boolean ticking, boolean sky, int section) {
        if (ticking || !delivered(key) || !retained.contains(key)) {
            return;
        }
        LightSections sections = light.get(key);
        if (sections == null) {
            sections = new LightSections(new BitSet(), new BitSet());
            light.put(key, sections);
        }
        (sky ? sections.sky() : sections.block()).set(section);
    }

    /** The nearest delivered columns with changed light sections that can be sent now, up to the budget. */
    public LongList lightPlan(int chunkBudget, LongPredicate sendable) {
        if (chunkBudget <= 0 || light.isEmpty()) {
            return LongList.of();
        }
        if (light.size() == 1) {
            long key = light.keySet().iterator().nextLong();
            return sendable.test(key) ? LongList.of(key) : LongList.of();
        }
        LongArrayList selected = null;
        LongList keys = retained.keys();
        for (int index = 0; index < keys.size() && (selected == null || selected.size() < chunkBudget); index++) {
            long key = keys.getLong(index);
            if (!light.containsKey(key) || !sendable.test(key)) {
                continue;
            }
            if (selected == null) {
                selected = new LongArrayList(Math.min(chunkBudget, 16));
            }
            selected.add(key);
        }
        return selected == null ? LongList.of() : selected;
    }

    public LightSections takeLight(long key) {
        return light.remove(key);
    }

    public void live(long key, boolean ticking) {
        if (ticking && delivered(key)) {
            live.add(key);
        } else {
            live.remove(key);
        }
    }

    public boolean live(long key) {
        return live.contains(key);
    }

    public LongList forgets(long tick) {
        if (leaving.isEmpty()) {
            return LongList.of();
        }
        LongArrayList forgotten = null;
        ObjectIterator<Long2LongMap.Entry> iterator = leaving.long2LongEntrySet().iterator();
        while (iterator.hasNext()) {
            Long2LongMap.Entry entry = iterator.next();
            if (tick - entry.getLongValue() < FORGET_HYSTERESIS_TICKS) {
                continue;
            }
            long key = entry.getLongKey();
            iterator.remove();
            version++;
            delivered.remove(key);
            dirty.remove(key);
            live.remove(key);
            failed.remove(key);
            light.remove(key);
            if (forgotten == null) {
                forgotten = new LongArrayList();
            }
            forgotten.add(key);
        }
        return forgotten == null ? LongList.of() : forgotten;
    }

    /**
     * The nearest columns that need sending and can be sent now, up to the budget. A nearer column still generating or
     * waiting for light is passed over rather than holding back the ready columns behind it.
     */
    public LongList plan(int chunkBudget, LongPredicate sendable) {
        return plan(chunkBudget, sendable, false);
    }

    LongList plan(int chunkBudget, LongPredicate sendable, boolean landing) {
        if (chunkBudget <= 0) {
            return LongList.of();
        }
        LongArrayList selected = null;
        LongList keys = retained.keys();
        // The stable ring order starts with the centre and its eight immediate neighbours.
        int end = landing ? Math.min(9, keys.size()) : keys.size();
        // Only skip past first deliveries. Edits can affect any retained column, including the
        // prefix. Columns waiting on generation, lighting or the byte budget must be retried.
        while (firstUnsent < end) {
            long key = keys.getLong(firstUnsent);
            if (!present(key) && needs(key)) {
                break;
            }
            firstUnsent++;
        }
        if (!landing && firstUnsent == end && dirty.size() == 1) {
            long key = dirty.iterator().nextLong();
            return needs(key) && sendable.test(key) ? LongList.of(key) : LongList.of();
        }
        int start = dirty.isEmpty() ? firstUnsent : 0;
        for (int index = start; index < end && (selected == null || selected.size() < chunkBudget); index++) {
            long key = keys.getLong(index);
            if (!needs(key) || !sendable.test(key)) {
                continue;
            }
            if (selected == null) {
                selected = new LongArrayList(Math.min(chunkBudget, 16));
            }
            selected.add(key);
        }
        return selected == null ? LongList.of() : selected;
    }

    public LongSet deliveredKeys() {
        return delivered.keySet();
    }

    public int deliveredCount() {
        return delivered.size();
    }

    public void clear() {
        firstUnsent = 0;
        version++;
        delivered.clear();
        dirty.clear();
        live.clear();
        failed.clear();
        leaving.clear();
        lightWaits.clear();
        light.clear();
    }

    /** Light section indices, from the light engine's lowest section, whose sky or block light changed. */
    public record LightSections(BitSet sky, BitSet block) {
    }
}
