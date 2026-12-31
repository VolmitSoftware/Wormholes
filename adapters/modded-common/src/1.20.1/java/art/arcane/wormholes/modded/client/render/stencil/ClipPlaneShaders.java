package art.arcane.wormholes.modded.client.render.stencil;

import org.jetbrains.annotations.Nullable;

import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Makes the vertex shaders write {@code gl_ClipDistance[0]} while they load. A program that leaves it out has undefined
 * clipping while the distance is enabled, so programs that must not be clipped write a constant.
 */
public final class ClipPlaneShaders {
    public static final String CLIP_PLANE = "WormholesClipPlane";
    public static final String CLIP_PLANE_DEFINE = "WORMHOLES_CLIP_PLANE";

    private static final String CLIP_DISTANCE = "gl_ClipDistance";
    private static final Pattern VERSION = Pattern.compile("(?m)^\\s*#version[^\\r\\n]*");
    private static final Pattern EXTENSION = Pattern.compile("(?m)^\\s*#extension[^\\r\\n]*");
    // The sky lies behind every opening.
    private static final Set<String> UNCLIPPED = Set.of("position", "position_tex");

    private ClipPlaneShaders() {
    }

    static boolean unclipped(String program) {
        return UNCLIPPED.contains(program);
    }

    /** Adds the clip distance to a vertex shader, or nothing when it already has one or its header cannot take the plane. */
    public static Optional<String> vertex(String program, String source) {
        return vertex(program, source, null);
    }

    /** As {@link #vertex(String, String)}, with a second plane in {@code gl_ClipDistance[1]} read from the uniform {@code nearPlane}. */
    public static Optional<String> vertex(String program, String source, @Nullable String nearPlane) {
        if (source.contains(CLIP_DISTANCE) || source.contains(CLIP_PLANE) || nearPlane != null && source.contains(nearPlane)) {
            return Optional.empty();
        }
        int main = ShaderMain.position(source);
        Matcher version = VERSION.matcher(source);
        if (main < 0 || !version.find() || version.start() > main) {
            return Optional.empty();
        }
        if (unclipped(program)) {
            return ShaderMain.wrap(source, "    gl_ClipDistance[0] = 1.0;\n");
        }
        // An extension has to come before everything that is not a directive.
        int header = version.end();
        Matcher extension = EXTENSION.matcher(source);
        while (extension.find() && extension.start() < main) {
            header = Math.max(header, extension.end());
        }
        String declared = source.substring(0, header) + "\n#define " + CLIP_PLANE_DEFINE + uniform(CLIP_PLANE)
            + (nearPlane == null ? "" : uniform(nearPlane)) + source.substring(header);
        return ShaderMain.wrap(declared, distance(0, CLIP_PLANE) + (nearPlane == null ? "" : distance(1, nearPlane)));
    }

    private static String uniform(String plane) {
        return "\nuniform vec4 " + plane + ";";
    }

    private static String distance(int index, String plane) {
        return "    gl_ClipDistance[" + index + "] = dot(gl_Position, " + plane + ");\n";
    }
}
