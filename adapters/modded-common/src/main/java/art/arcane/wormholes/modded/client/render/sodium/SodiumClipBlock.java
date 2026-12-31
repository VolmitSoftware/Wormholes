package art.arcane.wormholes.modded.client.render.sodium;

import art.arcane.wormholes.modded.client.render.stencil.ClipPlaneShaders;
import com.mojang.logging.LogUtils;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Adds the destination plane to the end of the uniform block that every Sodium terrain shader includes. */
public final class SodiumClipBlock {
    public static final Identifier GLOBALS = Identifier.fromNamespaceAndPath("sodium", "shaders/include/globals.glsl");
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Pattern BLOCK =
        Pattern.compile("layout\\s*\\([^)]*\\bstd140\\b[^)]*\\)\\s*uniform\\s+u_Globals\\s*\\{([^}]*)\\}\\s*;");
    private static final int UNKNOWN = -1;
    private static final int PLANE_ALIGNMENT = 16;
    // Shader sources can load off the render thread.
    private static volatile int planeOffset = UNKNOWN;

    private SodiumClipBlock() {
    }

    /** Forgets the offset, so a pack that replaces the include cannot keep the one of the source before it. */
    public static void reset() {
        planeOffset = UNKNOWN;
    }

    public static boolean ready() {
        return planeOffset != UNKNOWN;
    }

    /** Byte offset of the plane in Sodium's globals, or -1 when not {@link #ready()}. */
    public static int planeOffset() {
        return planeOffset;
    }

    public static String extend(String source) {
        Optional<Extended> extended = withPlane(source);
        if (extended.isEmpty()) {
            LOGGER.warn("Portal views render without Sodium terrain clipping: u_Globals in {} cannot be extended", GLOBALS);
            return source;
        }
        planeOffset = extended.get().planeOffset();
        return extended.get().source();
    }

    static Optional<Extended> withPlane(String source) {
        Matcher block = BLOCK.matcher(source);
        if (source.contains(ClipPlaneShaders.CLIP_PLANE) || !block.find()) {
            return Optional.empty();
        }
        String members = block.group(1);
        int end = Std140Block.end(members);
        if (end < 0) {
            return Optional.empty();
        }
        int line = source.lastIndexOf('\n', block.start()) + 1;
        String extended = source.substring(0, line)
            + "#define " + ClipPlaneShaders.CLIP_PLANE_DEFINE + "\n"
            + source.substring(line, block.start(1))
            + members.stripTrailing()
            + "\n    vec4 " + ClipPlaneShaders.CLIP_PLANE + ";\n"
            + source.substring(block.end(1));
        return Optional.of(new Extended(extended, Std140Block.align(end, PLANE_ALIGNMENT)));
    }

    record Extended(String source, int planeOffset) {
    }
}
