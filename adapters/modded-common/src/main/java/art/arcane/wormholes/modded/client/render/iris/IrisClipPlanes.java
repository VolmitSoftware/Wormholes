/*
 * Derived from Immersive Portals (https://github.com/iPortalTeam/ImmersivePortalsMod),
 * Copyright 2020 qouteall, licensed under the Apache License, Version 2.0.
 * Modified for Wormholes: the clip equation upload of MixinIrisSodiumShader and FrontClipping, applied to every clipped Iris
 * program with the clip distance that program's transformation chose.
 */
package art.arcane.wormholes.modded.client.render.iris;

import org.joml.Vector4f;
import org.joml.Vector4fc;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;

import java.util.ArrayDeque;

public final class IrisClipPlanes {
    private static final int MAX_DISTANCES = 8;
    private static final ArrayDeque<Planes> PLANES = new ArrayDeque<>();
    private static int enabled = -1;

    private IrisClipPlanes() {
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

    /**
     * Uploads the open layer's plane to a clipped program in the space that program clips in. A layer without a world
     * plane leaves shadow programs unclipped.
     */
    public static void apply(int location, int distance, Space space) {
        Planes planes = PLANES.peek();
        apply(location, distance, planes == null ? null : switch (space) {
            case CLIP -> planes.clip();
            case VIEW -> planes.view();
            case WORLD -> planes.world();
        });
    }

    public static void apply(int location, int distance, Vector4fc plane) {
        if (plane == null || location < 0) {
            release();
            return;
        }
        if (enabled != distance) {
            release();
            GL11C.glEnable(GL30C.GL_CLIP_DISTANCE0 + distance);
            enabled = distance;
        }
        GL20C.glUniform4f(location, plane.x(), plane.y(), plane.z(), plane.w());
    }

    public static void release() {
        if (enabled >= 0) {
            GL11C.glDisable(GL30C.GL_CLIP_DISTANCE0 + enabled);
            enabled = -1;
        }
    }

    /** Opens a layer's plane; {@code world} is camera-relative, null where the layer's shadow map needs no clipping. */
    static void push(Vector4fc view, Vector4fc clip, Vector4fc world) {
        PLANES.push(new Planes(new Vector4f(view), new Vector4f(clip), world == null ? null : new Vector4f(world)));
    }

    static void pop() {
        PLANES.pop();
        release();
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

    private record Planes(Vector4fc view, Vector4fc clip, Vector4fc world) {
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
}
