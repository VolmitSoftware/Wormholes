package art.arcane.optics.gravity;

import art.arcane.optics.crossing.GravityEase;
import art.arcane.optics.crossing.GravityFrame;
import art.arcane.optics.crossing.GravityLedger;
import art.arcane.optics.crossing.GravityRotations;
import art.arcane.optics.frame.AxisPermutation;
import art.arcane.optics.gravity.client.GravityRenderState;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import org.joml.Quaternionf;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * The owning copy's side of {@link GravityRuntime}: ledgers, guards, sync and the dispatch handles other copies call.
 */
final class GravityOwner {
    private static final Logger LOGGER = LoggerFactory.getLogger("Optics Gravity");
    private static final List<Map.Entry<String, Predicate<Object[]>>> VETOES = new CopyOnWriteArrayList<>();
    private static final List<Map.Entry<String, Consumer<Object[]>>> LISTENERS = new CopyOnWriteArrayList<>();
    private static final List<Map.Entry<String, Predicate<Object>>> HOLDS = new CopyOnWriteArrayList<>();

    private GravityOwner() {
    }

    static int frameIndex(Object entity) {
        return GravityRotations.index(GravityRuntime.frame((Entity) entity));
    }

    @SuppressWarnings("unchecked")
    static Object dispatch(String operation, Object[] wire) {
        int protocol = (Integer) wire[0];
        if (protocol < 1 || protocol > GravityRuntime.PROTOCOL) {
            throw new IllegalArgumentException("Unsupported gravity link protocol " + protocol);
        }
        return switch (operation) {
            case "turn" -> turn((Entity) wire[1], (String) wire[2], (Integer) wire[3], GravityRotations.rotation((Integer) wire[4]),
                (Integer) wire[5], (Integer) wire[6]);
            case "clear" -> clear((Entity) wire[1], (String) wire[2], (Integer) wire[3], (Integer) wire[4]);
            case "clearAll" -> clearAll((Entity) wire[1], (String) wire[2]);
            case "turnedBy" -> wire[1] instanceof GravityHolder holder && holder.opticsGravityLedger().contains((String) wire[2]);
            case "veto" -> {
                veto((String) wire[1], (Predicate<Object[]>) wire[2]);
                yield null;
            }
            case "listen" -> {
                listen((String) wire[1], (Consumer<Object[]>) wire[2]);
                yield null;
            }
            case "hold" -> {
                hold((String) wire[1], (Predicate<Object>) wire[2]);
                yield null;
            }
            case "present" -> present((Entity) wire[1], GravityRotations.frame((Integer) wire[2]), (Integer) wire[3], (Integer) wire[4]);
            case "modelRotation" -> modelRotation(wire[1]);
            case "setModelRotation" -> {
                modelRotation(wire[1], wire[2]);
                yield null;
            }
            default -> throw new IllegalArgumentException("Unknown gravity operation " + operation);
        };
    }

    static boolean turn(Entity entity, String source, int kind, AxisPermutation rotation, int easeTicks, int flags) {
        if (!(entity instanceof GravityHolder holder)) {
            return false;
        }
        GravityChange.Kind change = kind == GravityLedger.WORLD ? GravityChange.Kind.TURN_WORLD : GravityChange.Kind.TURN_LOCAL;
        return commit(entity, holder, holder.opticsGravityLedger().turn(source, kind, rotation), source, change, easeTicks, flags);
    }

    static boolean clear(Entity entity, String source, int easeTicks, int flags) {
        if (!(entity instanceof GravityHolder holder) || !holder.opticsGravityLedger().contains(source)) {
            return false;
        }
        return commit(entity, holder, holder.opticsGravityLedger().clear(source), source, GravityChange.Kind.CLEAR, easeTicks, flags);
    }

    static boolean clearAll(Entity entity, String reason) {
        if (!(entity instanceof GravityHolder holder) || holder.opticsGravityLedger().isEmpty()) {
            return false;
        }
        return commit(entity, holder, GravityLedger.EMPTY, reason, GravityChange.Kind.CLEAR_ALL, 0, GravityRuntime.KEEP_LOOK);
    }

    /**
     * Installs a ledger that was saved or carried over, without vetoes. Used on load, respawn and dimension change.
     */
    static void restore(Entity entity, GravityLedger ledger, String reason) {
        if (!(entity instanceof GravityHolder holder)) {
            return;
        }
        GravityFrame from = holder.opticsGravity();
        GravityFrame to = ledger.frame();
        if (!from.equals(to)) {
            MinecraftGravity.apply(entity, from, to, 0);
        }
        holder.opticsGravityLedger(ledger);
        holder.opticsGravityEase(GravityEase.settled(to));
        GravitySync.changed(entity, holder.opticsGravityEase(), 0);
        notifyListeners(entity, new GravityChange(reason, GravityChange.Kind.RESTORE, from, to, 0));
    }

    static void respawn(Entity entity, Entity previous, boolean alive) {
        if (!(previous instanceof GravityHolder before) || !(entity instanceof GravityHolder)) {
            return;
        }
        if (alive) {
            if (!before.opticsGravityLedger().isEmpty()) {
                restore(entity, before.opticsGravityLedger(), "dimension");
            }
        } else if (!before.opticsGravityLedger().isEmpty()) {
            notifyListeners(entity, new GravityChange("death", GravityChange.Kind.CLEAR_ALL, before.opticsGravity(), GravityFrame.WORLD, 0));
        }
    }

    static boolean present(Entity entity, GravityFrame frame, int easeTicks, int flags) {
        if (!(entity instanceof GravityHolder holder)) {
            return false;
        }
        if (entity.level() instanceof ServerLevel) {
            throw new IllegalStateException("Gravity frames on the server change only through ledger turns");
        }
        GravityFrame from = holder.opticsGravity();
        if (from.equals(frame)) {
            return false;
        }
        MinecraftGravity.apply(entity, from, frame, flags & GravityRuntime.KEEP_LOOK);
        holder.opticsGravityEase(new GravityEase(from, frame, entity.level().getGameTime(), easeTicks));
        return true;
    }

    static boolean held(Object entity) {
        for (Map.Entry<String, Predicate<Object>> hold : HOLDS) {
            if (hold.getValue().test(entity)) {
                return true;
            }
        }
        return false;
    }

    static void veto(String source, Predicate<Object[]> veto) {
        VETOES.add(Map.entry(source, veto));
    }

    static void listen(String source, Consumer<Object[]> listener) {
        LISTENERS.add(Map.entry(source, listener));
    }

    static void hold(String source, Predicate<Object> hold) {
        HOLDS.add(Map.entry(source, hold));
    }

    static Object modelRotation(Object renderState) {
        return renderState instanceof GravityRenderState state ? state.opticsModelRotation() : null;
    }

    static void modelRotation(Object renderState, Object rotation) {
        if (renderState instanceof GravityRenderState state) {
            state.opticsModelRotation((Quaternionf) rotation);
        }
    }

    private static boolean commit(Entity entity, GravityHolder holder, GravityLedger after, String source, GravityChange.Kind kind,
                                  int easeTicks, int flags) {
        GravityLedger before = holder.opticsGravityLedger();
        if (after.equals(before)) {
            return false;
        }
        GravityFrame from = before.frame();
        GravityFrame to = after.frame();
        GravityChange change = new GravityChange(source, kind, from, to, flags);
        Object[] event = change.wire(entity);
        for (Map.Entry<String, Predicate<Object[]>> veto : VETOES) {
            if (veto.getValue().test(event)) {
                return false;
            }
        }
        if (!from.equals(to) && !MinecraftGravity.apply(entity, from, to, flags)) {
            return false;
        }
        holder.opticsGravityLedger(after);
        if (!from.equals(to)) {
            holder.opticsGravityEase(new GravityEase(from, to, entity.level().getGameTime(), easeTicks));
            GravitySync.changed(entity, holder.opticsGravityEase(), flags);
        }
        notifyListeners(entity, change);
        return true;
    }

    private static void notifyListeners(Entity entity, GravityChange change) {
        Object[] event = change.wire(entity);
        for (Map.Entry<String, Consumer<Object[]>> listener : LISTENERS) {
            try {
                listener.getValue().accept(event);
            } catch (RuntimeException failure) {
                LOGGER.error("Gravity listener {} failed", listener.getKey(), failure);
            }
        }
    }
}
