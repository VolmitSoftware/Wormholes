package art.arcane.wormholes.modded.client.render.dh;

import art.arcane.wormholes.modded.client.render.stencil.ClipShaderTransformation;
import com.seibel.distanthorizons.api.DhApi;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBeforeRenderPassEvent;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiEventParam;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiRenderParam;
import com.seibel.distanthorizons.api.objects.math.DhApiMat4f;
import net.irisshaders.iris.uniforms.CapturedRenderingState;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector4f;
import org.joml.Vector4fc;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;

import java.util.Optional;

/**
 * Clips a portal view's Distant Horizons LODs at the portal plane, so terrain between the view's eye and the
 * destination opening never shows in the view, and optionally at a near plane, so LODs start where the view's streamed
 * terrain ends. Every DH vertex shader, and every DH program a shader pack builds, is patched to write
 * {@code gl_ClipDistance[0]} and {@code [1]} from clip-space plane uniforms that default to zero and so keep every
 * vertex. While a view's pass runs, the view-space planes are turned into each program's clip space as the program is
 * bound: DH's own terrain program with DH's LOD projection, a pack's program with the projection Iris builds for it.
 * Render thread only; Distant Horizons must be present.
 */
final class DhClipPlanes {
    private static final String NEAR_PLANE = "WormholesDhNearPlane";
    private static final String PORTAL_DISTANCE = "    gl_ClipDistance[0] = dot(gl_Position, " + ClipShaderTransformation.CLIP_PLANE + ");\n";
    private static final String PORTAL_UNIFORM = "uniform vec4 " + ClipShaderTransformation.CLIP_PLANE + ";\n";

    private static Vector4fc viewPlane;
    private static Vector4fc nearPlane;
    private static boolean listening;
    private static float nearClip;
    private static float farClip;

    private DhClipPlanes() {
    }

    /** Patches a DH vertex shader source as DH loads it. */
    static void patch(String path, StringBuilder source) {
        if (!path.endsWith(".vert")) {
            return;
        }
        Optional<String> patched = transform(path, source.toString());
        if (patched.isPresent()) {
            source.setLength(0);
            source.append(patched.get());
        }
    }

    /** Patches the vertex source of a DH program a shader pack builds. */
    static String vertex(String source) {
        return source == null ? null : transform("dh", source).orElse(source);
    }

    /** The portal clip patch every core shader gets, plus the near plane in {@code gl_ClipDistance[1]}. */
    private static Optional<String> transform(String name, String source) {
        return ClipShaderTransformation.vertex(name, source).filter(patched -> patched.contains(PORTAL_DISTANCE))
            .map(patched -> patched.replace(PORTAL_UNIFORM, PORTAL_UNIFORM + "uniform vec4 " + NEAR_PLANE + ";\n")
                .replace(PORTAL_DISTANCE, PORTAL_DISTANCE + "    gl_ClipDistance[1] = dot(gl_Position, " + NEAR_PLANE + ");\n"));
    }

    /**
     * Clips the DH passes run until {@link #restore} at the view-space {@code plane}, whose positive side is kept, or
     * not at all when it is {@code null}, and drops LODs within {@code nearDepth} blocks along the view axis when it is
     * positive.
     */
    static State open(Vector4fc plane, float nearDepth) {
        if (!listening) {
            listening = true;
            DhApi.events.bind(DhApiBeforeRenderPassEvent.class, new DhApiBeforeRenderPassEvent() {
                @Override
                public void beforeRender(DhApiEventParam<DhApiRenderParam> event) {
                    passStarted(event.value);
                }
            });
        }
        State state = new State(GL11C.glIsEnabled(GL30C.GL_CLIP_DISTANCE0), GL11C.glIsEnabled(GL30C.GL_CLIP_DISTANCE1));
        viewPlane = plane;
        nearPlane = nearDepth > 0.0F ? new Vector4f(0.0F, 0.0F, -1.0F, -nearDepth) : null;
        enable(GL30C.GL_CLIP_DISTANCE0, viewPlane != null);
        enable(GL30C.GL_CLIP_DISTANCE1, nearPlane != null);
        return state;
    }

    /** Stops clipping DH passes and turns both clip distances off. */
    static void release() {
        viewPlane = null;
        nearPlane = null;
        enable(GL30C.GL_CLIP_DISTANCE0, false);
        enable(GL30C.GL_CLIP_DISTANCE1, false);
    }

    /** Stops clipping DH passes and puts the clip distances back as {@link #open} found them. */
    static void restore(State state) {
        viewPlane = null;
        nearPlane = null;
        enable(GL30C.GL_CLIP_DISTANCE0, state.portal());
        enable(GL30C.GL_CLIP_DISTANCE1, state.near());
    }

    private static void enable(int capability, boolean enabled) {
        if (enabled) {
            GL11C.glEnable(capability);
        } else {
            GL11C.glDisable(capability);
        }
    }

    /** DH bound its LOD program and fires this before each LOD pass. */
    private static void passStarted(DhApiRenderParam parameters) {
        nearClip = parameters.nearClipPlane;
        farClip = parameters.farClipPlane;
        if (viewPlane != null || nearPlane != null) {
            upload(GL11C.glGetInteger(GL20C.GL_CURRENT_PROGRAM), matrix(parameters.dhProjectionMatrix));
        }
    }

    /** A shader pack's DH program was just bound. */
    static void packProgramBound() {
        Matrix4f projection = viewPlane == null && nearPlane == null ? null : packProjection();
        if (projection != null) {
            upload(GL11C.glGetInteger(GL20C.GL_CURRENT_PROGRAM), projection);
        }
    }

    /**
     * The projection Iris draws a shader pack's DH programs with: the current one's lens over DH's clip range, as of the
     * last DH pass. {@code null} before any pass has run.
     */
    static Matrix4f packProjection() {
        if (farClip <= nearClip) {
            return null;
        }
        Matrix4fc projection = CapturedRenderingState.INSTANCE.getGbufferProjection();
        return new Matrix4f().setPerspective(projection.perspectiveFov(), projection.m11() / projection.m00(), nearClip, farClip);
    }

    private static void upload(int program, Matrix4fc projection) {
        Matrix4f toClip = new Matrix4f(projection).invert().transpose();
        upload(program, ClipShaderTransformation.CLIP_PLANE, viewPlane, toClip);
        upload(program, NEAR_PLANE, nearPlane, toClip);
    }

    private static void upload(int program, String uniform, Vector4fc plane, Matrix4fc toClip) {
        int location = GL20C.glGetUniformLocation(program, uniform);
        if (location < 0) {
            return;
        }
        Vector4f clip = plane == null ? new Vector4f() : toClip.transform(new Vector4f(plane));
        GL20C.glUniform4f(location, clip.x, clip.y, clip.z, clip.w);
    }

    /** DH matrices are row-major. */
    private static Matrix4f matrix(DhApiMat4f matrix) {
        return new Matrix4f(matrix.m00, matrix.m10, matrix.m20, matrix.m30, matrix.m01, matrix.m11, matrix.m21, matrix.m31,
            matrix.m02, matrix.m12, matrix.m22, matrix.m32, matrix.m03, matrix.m13, matrix.m23, matrix.m33);
    }

    record State(boolean portal, boolean near) {
    }
}
