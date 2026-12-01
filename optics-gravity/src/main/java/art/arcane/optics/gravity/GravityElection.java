package art.arcane.optics.gravity;

import art.arcane.optics.shared.SharedRuntime;

import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.ToIntFunction;

/**
 * This copy's place in the shared election. It uses JDK types only, so the mixin config plugin can call it before
 * any Minecraft class may load.
 */
final class GravityElection {
    static final String SERVICE = "gravity";
    static final int PROTOCOL = 1;
    static final String CALL = "call";
    static final String FRAME = "frame";

    private static volatile Map<String, Object> registration;

    private GravityElection() {
    }

    static synchronized void register(String embedder) {
        if (registration == null) {
            BiFunction<String, Object[], Object> call = GravityElection::call;
            ToIntFunction<Object> frame = GravityElection::frame;
            registration = SharedRuntime.register(SERVICE, SharedRuntime.VERSION, PROTOCOL, embedder, Map.of(CALL, call, FRAME, frame));
        }
    }

    static Map<String, Object> registration() {
        return registration;
    }

    static boolean owns() {
        Map<String, Object> elected = SharedRuntime.owner(SERVICE);
        return elected == null || elected == registration;
    }

    private static Object call(String operation, Object[] arguments) {
        return GravityOwner.dispatch(operation, arguments);
    }

    private static int frame(Object entity) {
        return GravityOwner.frameIndex(entity);
    }
}
