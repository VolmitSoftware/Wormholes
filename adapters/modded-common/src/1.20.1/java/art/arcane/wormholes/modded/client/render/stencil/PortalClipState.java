package art.arcane.wormholes.modded.client.render.stencil;

import org.jetbrains.annotations.Nullable;
import org.joml.Vector4f;
import org.joml.Vector4fc;

/** The clip-space plane of the open view. Render thread only. */
public final class PortalClipState {
    /** Keeps every vertex. */
    public static final Vector4fc NONE = new Vector4f(0.0F, 0.0F, 0.0F, 1.0F);

    private static Vector4fc current = NONE;
    private static int revision = 1;

    private PortalClipState() {
    }

    /** Clips at {@code plane}, or stops clipping without one. */
    public static void set(@Nullable Vector4fc plane) {
        Vector4fc next = plane == null || plane == NONE ? NONE : new Vector4f(plane);
        if (!next.equals(current)) {
            revision++;
        }
        current = next;
    }

    /** The plane in use, {@link #NONE} when nothing is clipped. */
    public static Vector4fc current() {
        return current;
    }

    /** Grows with every change of the plane and is never 0. */
    public static int revision() {
        return revision;
    }
}
