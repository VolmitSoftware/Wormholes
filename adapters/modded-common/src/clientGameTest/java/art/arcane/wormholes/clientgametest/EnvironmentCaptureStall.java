package art.arcane.wormholes.clientgametest;

import java.util.ArrayList;
import java.util.List;

/**
 * Holds back the server's destination environment samples while armed, as a server too busy to run them for a while
 * does, and runs the held ones once released.
 */
public final class EnvironmentCaptureStall {
    private static final List<Runnable> HELD = new ArrayList<>();
    private static boolean armed;
    private static int stalled;

    private EnvironmentCaptureStall() {
    }

    public static synchronized void arm() {
        stalled = 0;
        armed = true;
    }

    /** Runs the held samples; on the server thread, where they run. */
    public static void release() {
        List<Runnable> held;
        synchronized (EnvironmentCaptureStall.class) {
            armed = false;
            held = new ArrayList<>(HELD);
            HELD.clear();
        }
        for (Runnable sample : held) {
            sample.run();
        }
    }

    /** Stops holding samples and forgets the held ones, for a test that ends before it could release them. */
    public static synchronized void disarm() {
        armed = false;
        HELD.clear();
    }

    /** The sample task the server runs instead of {@code sample}: while armed it is held back until release. */
    public static Runnable hold(Runnable sample) {
        return () -> {
            synchronized (EnvironmentCaptureStall.class) {
                if (armed) {
                    HELD.add(sample);
                    stalled++;
                    return;
                }
            }
            sample.run();
        };
    }

    public static synchronized int stalled() {
        return stalled;
    }
}
