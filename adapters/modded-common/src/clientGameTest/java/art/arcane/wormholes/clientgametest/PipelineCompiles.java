package art.arcane.wormholes.clientgametest;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/** Counts pipelines the graphics device compiles, on any backend, so a test can assert that a frame compiled none. */
public final class PipelineCompiles {
    private static final AtomicLong COMPILED = new AtomicLong();
    private static final List<String> CALLERS = new ArrayList<>();
    private static volatile boolean recording;

    private PipelineCompiles() {
    }

    public static void compiled() {
        COMPILED.incrementAndGet();
        if (recording) {
            synchronized (CALLERS) {
                CALLERS.add(caller());
            }
        }
    }

    public static long count() {
        return COMPILED.get();
    }

    /** Starts keeping the call site of each compile, for a test to name what compiled inside a window it measures. */
    public static void record() {
        synchronized (CALLERS) {
            CALLERS.clear();
        }
        recording = true;
    }

    public static List<String> recorded() {
        recording = false;
        synchronized (CALLERS) {
            return List.copyOf(CALLERS);
        }
    }

    private static String caller() {
        StringBuilder chain = new StringBuilder();
        for (StackTraceElement frame : Thread.currentThread().getStackTrace()) {
            String type = frame.getClassName();
            if (type.startsWith("art.arcane.wormholes.modded") || type.startsWith("net.minecraft.client.renderer") || type.startsWith("net.caffeinemc")) {
                if (!chain.isEmpty()) {
                    chain.append(" < ");
                }
                chain.append(type.substring(type.lastIndexOf('.') + 1)).append('.').append(frame.getMethodName());
                if (chain.length() > 300) {
                    break;
                }
            }
        }
        return chain.toString();
    }
}
