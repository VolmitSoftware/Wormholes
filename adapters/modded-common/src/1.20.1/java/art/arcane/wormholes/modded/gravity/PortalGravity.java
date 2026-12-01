package art.arcane.wormholes.modded.gravity;

import art.arcane.optics.crossing.GravityFrame;
import art.arcane.optics.frame.AxisPermutation;
import art.arcane.optics.gravity.GravityRuntime;
import art.arcane.optics.gravity.MinecraftGravity;
import art.arcane.wormholes.modded.WormholesModRuntime;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;

/**
 * Wormholes' use of the shared gravity runtime. Portals turn the frame under {@link #SOURCE} and clear only that tag.
 */
public final class PortalGravity {
    public static final String SOURCE = "wormholes:portal";
    private static final AtomicBoolean LISTENING = new AtomicBoolean();
    private static final AtomicBoolean HOLDING = new AtomicBoolean();

    private PortalGravity() {
    }

    public static boolean turn(Entity entity, AxisPermutation rotation) {
        return GravityRuntime.turnWorld(entity, SOURCE, rotation, 0, 0);
    }

    /**
     * Turns the entity by the world rotation that takes its current frame to {@code target}, under the portal tag.
     * Used to roll back or carry over a crossing.
     */
    public static boolean align(Entity entity, GravityFrame target) {
        GravityFrame current = GravityRuntime.frame(entity);
        if (current.equals(target)) {
            return false;
        }
        return turn(entity, target.orientation().compose(current.orientation().inverse()));
    }

    public static boolean clear(Entity entity, int flags) {
        return GravityRuntime.clear(entity, SOURCE, 0, flags);
    }

    public static boolean present(Entity entity, GravityFrame frame, int flags) {
        return GravityRuntime.present(entity, frame, flags);
    }

    public static void listen() {
        if (LISTENING.compareAndSet(false, true)) {
            GravityRuntime.listen(SOURCE, (entity, change) -> {
                if (change.from().equals(change.to()) || !(entity.level() instanceof ServerLevel level)) {
                    return;
                }
                WormholesModRuntime runtime = WormholesModRuntime.forServer(level.getServer());
                if (runtime != null && runtime.clientViews() != null) {
                    runtime.clientViews().entityGravity(entity, (change.flags() & GravityRuntime.KEEP_LOOK) != 0);
                }
            });
        }
    }

    public static void hold(Predicate<Entity> hold) {
        if (HOLDING.compareAndSet(false, true)) {
            GravityRuntime.hold(SOURCE, hold);
        }
    }

    public static AABB arrivalBounds(Entity entity, Vec3 feet, GravityFrame frame, double scaleFactor) {
        if (!Double.isFinite(scaleFactor) || scaleFactor <= 0.0D) {
            throw new IllegalArgumentException("Arrival scale must be finite and positive");
        }
        return MinecraftGravity.bounds(frame, entity.getDimensions(entity.getPose()), feet);
    }
}
