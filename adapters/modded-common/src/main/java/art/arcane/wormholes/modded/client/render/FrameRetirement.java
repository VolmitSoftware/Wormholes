package art.arcane.wormholes.modded.client.render;

import java.util.ArrayDeque;

/**
 * Closes GPU resources only once no frame can still draw them. A draw list built for a frame keeps raw references to
 * section meshes, and residency may drop a section after its list is built, so a dropped resource is closed when the
 * second frame after the one that dropped it begins: past every draw list of the dropping frame, including the lists
 * a shader pack's passes read one frame late.
 */
final class FrameRetirement<T extends AutoCloseable> {
    private static final long FRAMES_IN_USE = 2L;
    private final ArrayDeque<Retired<T>> retired = new ArrayDeque<>();

    void retire(T resource, long frame) {
        retired.addLast(new Retired<>(resource, frame));
    }

    /** Closes what was retired at least two frames before {@code frame}. */
    void closeBefore(long frame) {
        while (!retired.isEmpty() && frame - retired.peekFirst().frame() >= FRAMES_IN_USE) {
            close(retired.pollFirst().resource());
        }
    }

    void closeAll() {
        while (!retired.isEmpty()) {
            close(retired.pollFirst().resource());
        }
    }

    int size() {
        return retired.size();
    }

    private static void close(AutoCloseable resource) {
        try {
            resource.close();
        } catch (RuntimeException failure) {
            throw failure;
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    private record Retired<T>(T resource, long frame) {
    }
}
