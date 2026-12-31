package art.arcane.wormholes.modded.client.render.stencil;

import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Makes the vanilla vertex shaders write {@code gl_ClipDistance[0]} while they load. A program that leaves it out has
 * undefined clipping while the distance is enabled, so programs that must not be clipped write a constant.
 */
public final class ClipPlaneShaders {
    public static final String CLIP_PLANE = "WormholesClipPlane";
    public static final String CLIP_PLANE_DEFINE = "WORMHOLES_CLIP_PLANE";
    public static final String DEPTH_ZERO_TO_ONE_DEFINE = "WORMHOLES_DEPTH_IS_ZERO_TO_ONE";
    public static final String PROJECTION_INCLUDE = NativeShaderImports.PROJECTION;
    public static final String SODIUM_GLOBALS_INCLUDE = NativeShaderImports.SODIUM_GLOBALS;

    private static final String CLIP_DISTANCE = "gl_ClipDistance";
    private static final Pattern PROJECTION_BLOCK =
        Pattern.compile("layout\\s*\\([^)]*\\bstd140\\b[^)]*\\)\\s*uniform\\s+Projection\\s*\\{[^}]*?\\bmat4\\s+ProjMat\\s*;");
    private static final Pattern VERSION = Pattern.compile("(?m)^\\s*#version[^\\r\\n]*");
    // The sky lies behind every opening.
    private static final Set<String> UNCLIPPED = Set.of("minecraft:core/sky", "minecraft:core/stars", "minecraft:core/panorama");
    private static final String UNCUT = "    gl_ClipDistance[0] = 1.0;\n";
    private static final String CUT = "#ifdef " + CLIP_PLANE_DEFINE + "\n"
        + "    gl_ClipDistance[0] = dot(gl_Position, " + CLIP_PLANE + ");\n"
        + "#else\n" + UNCUT + "#endif\n";

    private ClipPlaneShaders() {
    }

    /** Adds the clip plane to the projection block, or nothing when the block is missing or already has it. */
    public static Optional<String> projection(String source) {
        Matcher block = PROJECTION_BLOCK.matcher(source);
        if (source.contains(CLIP_PLANE) || !block.find()) {
            return Optional.empty();
        }
        int line = source.lastIndexOf('\n', block.start()) + 1;
        return Optional.of(source.substring(0, line) + "#define " + CLIP_PLANE_DEFINE + "\n" + source.substring(line, block.end())
            + "\n    vec4 " + CLIP_PLANE + ";" + source.substring(block.end()));
    }

    /** Adds the clip distance to a vertex shader, or nothing when it writes its own or has no single {@code main}. */
    public static Optional<String> vertex(String id, String source) {
        if (source.contains(CLIP_DISTANCE)) {
            return Optional.empty();
        }
        boolean clipped = !UNCLIPPED.contains(id) && (source.contains(PROJECTION_INCLUDE) || source.contains(SODIUM_GLOBALS_INCLUDE));
        return ShaderMain.wrap(source, clipped ? CUT : UNCUT);
    }

    public static String stencilDepth(String source, boolean zeroToOne) {
        if (!source.contains(DEPTH_ZERO_TO_ONE_DEFINE)) {
            return source;
        }
        Matcher version = VERSION.matcher(source);
        if (!version.find()) {
            return source;
        }
        return source.substring(0, version.end()) + "\n#define " + DEPTH_ZERO_TO_ONE_DEFINE + " " + (zeroToOne ? "1" : "0")
            + source.substring(version.end());
    }
}
