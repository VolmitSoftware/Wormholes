package art.arcane.wormholes.modded.client.render.iris;

import org.jetbrains.annotations.Nullable;
import org.joml.Vector4f;
import org.joml.Vector4fc;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;

/**
 * The clip planes of the open portal layers and the one clip distance enabled for them. Render thread only. Loads without
 * Iris, and opening or closing a layer touches no GL state while no distance is enabled, so it also works without a context.
 */
public final class IrisClipUniforms {
    private static final int MAX_DISTANCES = 8;
    private static final int NONE = -1;
    private static Scope current;
    private static int enabled = NONE;

    private IrisClipUniforms() {
    }

    /** Opens a layer clipped by one plane, given in view space, clip space and camera-relative world space. */
    public static Scope open(Vector4fc view, Vector4fc clip, @Nullable Vector4fc world) {
        current = new Scope(current, view, clip, world);
        return current;
    }

    /** Clips the program in use by the innermost layer's plane. */
    public static void upload(int location, int distance, Space space) {
        upload(location, distance, plane(space));
    }

    /** Clips the program in use by the plane. Without a plane or a uniform the program stays unclipped. */
    public static void upload(int location, int distance, @Nullable Vector4fc plane) {
        if (plane == null || location < 0) {
            release();
            return;
        }
        if (enabled != distance) {
            // Clipping is undefined while a distance is enabled that the program does not write.
            release();
            GL11C.glEnable(GL30C.GL_CLIP_DISTANCE0 + distance);
            enabled = distance;
        }
        GL20C.glUniform4f(location, plane.x(), plane.y(), plane.z(), plane.w());
    }

    public static void release() {
        if (enabled == NONE) {
            return;
        }
        GL11C.glDisable(GL30C.GL_CLIP_DISTANCE0 + enabled);
        enabled = NONE;
    }

    static @Nullable Vector4fc plane(Space space) {
        if (current == null) {
            return null;
        }
        return switch (space) {
            case CLIP -> current.clip;
            case VIEW -> current.view;
            case WORLD -> current.world;
        };
    }

    public static State capture() {
        int distances = 0;
        for (int distance = 0; distance < MAX_DISTANCES; distance++) {
            if (GL11C.glIsEnabled(GL30C.GL_CLIP_DISTANCE0 + distance)) {
                distances |= 1 << distance;
            }
        }
        return new State(distances, enabled);
    }

    public record State(int distances, int enabledDistance) {
        public void restore() {
            for (int distance = 0; distance < MAX_DISTANCES; distance++) {
                if ((distances & (1 << distance)) != 0) {
                    GL11C.glEnable(GL30C.GL_CLIP_DISTANCE0 + distance);
                } else {
                    GL11C.glDisable(GL30C.GL_CLIP_DISTANCE0 + distance);
                }
            }
            enabled = enabledDistance;
        }
    }

    /** The space a clipped program measures its distance to the plane in. */
    public enum Space {
        /** The final clip-space position. */
        CLIP,
        /** The position the program's model-view places, before projection. */
        VIEW,
        /** The camera-relative position, as a shadow program reaches it before the shadow view. */
        WORLD
    }

    public static final class Scope implements AutoCloseable {
        private final Scope enclosing;
        private final Vector4fc view;
        private final Vector4fc clip;
        private final Vector4fc world;
        private boolean closed;

        private Scope(@Nullable Scope enclosing, Vector4fc view, Vector4fc clip, @Nullable Vector4fc world) {
            this.enclosing = enclosing;
            this.view = new Vector4f(view);
            this.clip = new Vector4f(clip);
            this.world = world == null ? null : new Vector4f(world);
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            if (current != this) {
                throw new IllegalStateException("Iris clip planes closed while an inner portal layer is open");
            }
            closed = true;
            current = enclosing;
            release();
        }
    }
}
