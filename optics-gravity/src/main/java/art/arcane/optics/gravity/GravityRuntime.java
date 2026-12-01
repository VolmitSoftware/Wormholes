package art.arcane.optics.gravity;

import art.arcane.optics.crossing.GravityEase;
import art.arcane.optics.crossing.GravityFrame;
import art.arcane.optics.crossing.GravityLedger;
import art.arcane.optics.crossing.GravityRotations;
import art.arcane.optics.frame.AxisPermutation;
import art.arcane.optics.shared.SharedRuntime;
import net.minecraft.world.entity.Entity;

import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

/**
 * The one entry point for gravity frames. Every embedded copy of Optics registers with {@link SharedRuntime}; the
 * elected owner holds the ledgers and applies the hooks, and every other copy forwards here with plain values only.
 */
public final class GravityRuntime {
    public static final String SERVICE = GravityElection.SERVICE;
    public static final int PROTOCOL = GravityElection.PROTOCOL;
    public static final int KEEP_LOOK = 1;
    public static final int FIT = 2;
    public static final int DEFAULT = KEEP_LOOK | FIT;
    private static volatile Remote remote;

    private GravityRuntime() {
    }

    public static boolean owner() {
        return remote() == null;
    }

    public static String ownerEmbedder() {
        Map<String, Object> elected = SharedRuntime.owner(SERVICE);
        return elected == null ? null : (String) elected.get(SharedRuntime.EMBEDDER);
    }

    public static GravityFrame frame(Entity entity) {
        if (entity instanceof GravityHolder holder) {
            return holder.opticsGravity();
        }
        Remote link = remote();
        return link == null || entity == null ? GravityFrame.WORLD : GravityRotations.frame(link.frame().applyAsInt(entity));
    }

    public static boolean turnLocal(Entity entity, String source, AxisPermutation rotation, int easeTicks) {
        return turn(entity, source, GravityLedger.LOCAL, rotation, easeTicks, DEFAULT);
    }

    public static boolean turnLocal(Entity entity, String source, AxisPermutation rotation, int easeTicks, int flags) {
        return turn(entity, source, GravityLedger.LOCAL, rotation, easeTicks, flags);
    }

    public static boolean turnWorld(Entity entity, String source, AxisPermutation rotation, int easeTicks) {
        return turn(entity, source, GravityLedger.WORLD, rotation, easeTicks, DEFAULT);
    }

    public static boolean turnWorld(Entity entity, String source, AxisPermutation rotation, int easeTicks, int flags) {
        return turn(entity, source, GravityLedger.WORLD, rotation, easeTicks, flags);
    }

    public static boolean clear(Entity entity, String source) {
        return clear(entity, source, 0, DEFAULT);
    }

    public static boolean clear(Entity entity, String source, int easeTicks, int flags) {
        Objects.requireNonNull(entity, "entity");
        GravityLedger.requireSource(source);
        requireEase(easeTicks);
        Remote link = remote();
        if (link != null) {
            return (Boolean) link.call("clear", entity, source, easeTicks, flags);
        }
        return GravityOwner.clear(entity, source, easeTicks, flags);
    }

    public static boolean clearAll(Entity entity, String reason) {
        Objects.requireNonNull(entity, "entity");
        Objects.requireNonNull(reason, "reason");
        Remote link = remote();
        if (link != null) {
            return (Boolean) link.call("clearAll", entity, reason);
        }
        return GravityOwner.clearAll(entity, reason);
    }

    public static boolean turnedBy(Entity entity, String source) {
        Objects.requireNonNull(entity, "entity");
        Remote link = remote();
        if (link != null) {
            return (Boolean) link.call("turnedBy", entity, source);
        }
        return entity instanceof GravityHolder holder && holder.opticsGravityLedger().contains(source);
    }

    public static void veto(String source, GravityVeto veto) {
        GravityLedger.requireSource(source);
        Objects.requireNonNull(veto, "veto");
        Predicate<Object[]> wire = event -> veto.refuse((Entity) event[0], GravityChange.of(event));
        Remote link = remote();
        if (link != null) {
            link.call("veto", source, wire);
        } else {
            GravityOwner.veto(source, wire);
        }
    }

    public static void listen(String source, GravityListener listener) {
        GravityLedger.requireSource(source);
        Objects.requireNonNull(listener, "listener");
        Consumer<Object[]> wire = event -> listener.changed((Entity) event[0], GravityChange.of(event));
        Remote link = remote();
        if (link != null) {
            link.call("listen", source, wire);
        } else {
            GravityOwner.listen(source, wire);
        }
    }

    public static void hold(String source, Predicate<Entity> hold) {
        GravityLedger.requireSource(source);
        Objects.requireNonNull(hold, "hold");
        Predicate<Object> wire = entity -> hold.test((Entity) entity);
        Remote link = remote();
        if (link != null) {
            link.call("hold", source, wire);
        } else {
            GravityOwner.hold(source, wire);
        }
    }

    /**
     * Client-side display state only: prediction ahead of the server, and client-only copies of entities. Refused for
     * entities in a server level, where only ledger turns change the frame.
     */
    public static boolean present(Entity entity, GravityFrame frame, int flags) {
        return present(entity, frame, 0, flags);
    }

    public static boolean present(Entity entity, GravityFrame frame, int easeTicks, int flags) {
        Objects.requireNonNull(entity, "entity");
        Objects.requireNonNull(frame, "frame");
        requireEase(easeTicks);
        Remote link = remote();
        if (link != null) {
            return (Boolean) link.call("present", entity, GravityRotations.index(frame), easeTicks, flags);
        }
        return GravityOwner.present(entity, frame, easeTicks, flags);
    }

    /**
     * The model rotation a render state carries, or null in the world frame. The render state is Minecraft's
     * {@code EntityRenderState}; the rotation is a JOML {@code Quaternionf}. Typed as Object so the server never loads
     * client classes.
     */
    public static Object modelRotation(Object renderState) {
        Remote link = remote();
        if (link != null) {
            return link.call("modelRotation", renderState);
        }
        return GravityOwner.modelRotation(renderState);
    }

    public static void modelRotation(Object renderState, Object rotation) {
        Remote link = remote();
        if (link != null) {
            link.call("setModelRotation", renderState, rotation);
        } else {
            GravityOwner.modelRotation(renderState, rotation);
        }
    }

    public static GravityEase ease(Entity entity) {
        if (entity instanceof GravityHolder holder) {
            return holder.opticsGravityEase();
        }
        GravityFrame frame = frame(entity);
        return GravityEase.settled(frame);
    }

    private static boolean turn(Entity entity, String source, int kind, AxisPermutation rotation, int easeTicks, int flags) {
        Objects.requireNonNull(entity, "entity");
        GravityLedger.requireSource(source);
        int index = GravityRotations.index(rotation);
        requireEase(easeTicks);
        Remote link = remote();
        if (link != null) {
            return (Boolean) link.call("turn", entity, source, kind, index, easeTicks, flags);
        }
        return GravityOwner.turn(entity, source, kind, GravityRotations.rotation(index), easeTicks, flags);
    }

    private static void requireEase(int easeTicks) {
        if (easeTicks < 0 || easeTicks > GravityEase.MAX_TICKS) {
            throw new IllegalArgumentException("Ease must be 0 to " + GravityEase.MAX_TICKS + " ticks: " + easeTicks);
        }
    }

    @SuppressWarnings("unchecked")
    private static Remote remote() {
        Remote cached = remote;
        if (cached != null) {
            return cached.local() ? null : cached;
        }
        Map<String, Object> elected = SharedRuntime.owner(SERVICE);
        if (elected == null) {
            return null;
        }
        Map<String, Object> handles = (Map<String, Object>) elected.get(SharedRuntime.HANDLES);
        Remote resolved = elected == GravityElection.registration() ? Remote.LOCAL
            : new Remote((BiFunction<String, Object[], Object>) handles.get(GravityElection.CALL), (ToIntFunction<Object>) handles.get(GravityElection.FRAME));
        remote = resolved;
        return resolved.local() ? null : resolved;
    }

    private record Remote(BiFunction<String, Object[], Object> handle, ToIntFunction<Object> frame) {
        static final Remote LOCAL = new Remote(null, null);

        boolean local() {
            return handle == null;
        }

        Object call(String operation, Object... arguments) {
            Object[] wire = new Object[arguments.length + 1];
            wire[0] = PROTOCOL;
            System.arraycopy(arguments, 0, wire, 1, arguments.length);
            return handle.apply(operation, wire);
        }
    }
}
