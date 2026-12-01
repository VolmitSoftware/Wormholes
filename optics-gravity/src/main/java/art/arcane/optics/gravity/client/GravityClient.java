package art.arcane.optics.gravity.client;

import art.arcane.optics.crossing.GravityEase;
import art.arcane.optics.crossing.GravityFrame;
import art.arcane.optics.gravity.GravityHolder;
import art.arcane.optics.gravity.GravityHooks;
import art.arcane.optics.gravity.GravityRuntime;
import art.arcane.optics.gravity.GravityWire;
import art.arcane.optics.transform.Quaternion;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import org.joml.Quaternionf;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * The owning copy's client side: applies {@code optics:gravity} updates on the client thread, waits for entities that
 * have not spawned yet and for sources that hold an entity, and eases the camera and model.
 */
public final class GravityClient {
    private static final int MAX_PENDING = 256;
    private static final long WAIT_TICKS = 200L;
    private static final Queue<byte[]> INBOX = new ConcurrentLinkedQueue<>();
    private static final Map<Integer, Pending> PENDING = new LinkedHashMap<>();

    private GravityClient() {
    }

    public static void receive(byte[] data) {
        INBOX.add(data);
    }

    public static void tick(ClientLevel level) {
        if (level == null) {
            INBOX.clear();
            PENDING.clear();
            return;
        }
        long now = level.getGameTime();
        byte[] data;
        while ((data = INBOX.poll()) != null) {
            GravityWire.Message message = GravityWire.decode(data);
            if (message == null) {
                continue;
            }
            if (PENDING.size() >= MAX_PENDING && !PENDING.containsKey(message.entityId())) {
                PENDING.remove(PENDING.keySet().iterator().next());
            }
            PENDING.put(message.entityId(), new Pending(message, now + WAIT_TICKS));
        }
        Iterator<Pending> iterator = PENDING.values().iterator();
        while (iterator.hasNext()) {
            Pending next = iterator.next();
            if (now >= next.expiresAt() || apply(level.getEntity(next.message().entityId()), next.message())) {
                iterator.remove();
            }
        }
    }

    static boolean apply(Entity entity, GravityWire.Message message) {
        if (!(entity instanceof GravityHolder holder)) {
            return false;
        }
        if (GravityHooks.held(entity)) {
            return false;
        }
        GravityEase ease = message.ease();
        GravityFrame current = holder.opticsGravity();
        if (current.equals(ease.to())) {
            return true;
        }
        GravityHooks.apply(entity, current, ease.to(), message.flags() & GravityRuntime.KEEP_LOOK);
        holder.opticsGravityEase(ease.ticks() == 0 ? GravityEase.settled(ease.to()) : new GravityEase(current, ease.to(), ease.startTick(), ease.ticks()));
        return true;
    }

    /**
     * The eased world rotation of an entity's frame, or null when it rests in the world frame.
     */
    public static Quaternionf rotation(Entity entity, float partialTicks) {
        if (!(entity instanceof GravityHolder holder)) {
            return null;
        }
        GravityEase ease = holder.opticsGravityEase();
        double time = entity.level().getGameTime() + partialTicks;
        if (ease.to().equals(GravityFrame.WORLD) && ease.done(time)) {
            return null;
        }
        Quaternion rotation = ease.rotation(time);
        return new Quaternionf((float) rotation.x(), (float) rotation.y(), (float) rotation.z(), (float) rotation.w());
    }

    private record Pending(GravityWire.Message message, long expiresAt) {
    }
}
