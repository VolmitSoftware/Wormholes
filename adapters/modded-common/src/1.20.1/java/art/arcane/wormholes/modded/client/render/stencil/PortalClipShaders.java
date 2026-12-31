package art.arcane.wormholes.modded.client.render.stencil;

import com.mojang.blaze3d.shaders.Program;
import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import org.lwjgl.opengl.GL20C;
import org.slf4j.Logger;

import java.util.List;
import java.util.Optional;

/**
 * Makes every core vertex shader clip at the plane of the open view, see {@link ClippedProgram}. A shader that does not
 * compile that way is compiled as it was. While one of the game's own did not, views are cut by their projection instead.
 * Render thread only.
 */
public final class PortalClipShaders {
    private static final Logger LOGGER = LogUtils.getLogger();

    private static final Int2ObjectOpenHashMap<List<String>> originals = new Int2ObjectOpenHashMap<>();
    private static boolean loading;
    private static int patched;
    private static int failed;
    private static boolean ready;
    private static int generation;

    private PortalClipShaders() {
    }

    /** Called before core shaders reload. */
    public static void beginLoad() {
        loading = true;
        patched = 0;
        failed = 0;
        originals.clear();
    }

    /** Called after core shaders reload. */
    public static void endLoad() {
        loading = false;
        ready = patched > 0 && failed == 0;
        originals.clear();
        generation++;
        if (failed > 0) {
            LOGGER.warn("Portal clip planes: {} of {} patched vertex shaders failed to compile; portal layers clip by oblique projection",
                failed, patched + failed);
        } else {
            LOGGER.info("Portal clip planes: patched {} vertex shaders", patched);
        }
    }

    public static int generation() {
        return generation;
    }

    /** Whether layers can clip with {@code gl_ClipDistance}; otherwise they use the oblique projection. */
    public static boolean ready() {
        return ready;
    }

    public static int failures() {
        return failed;
    }

    /** Rewrites a preprocessed vertex shader for the program named {@code name}; other stages pass through. */
    public static List<String> source(int shader, Program.Type type, String name, List<String> source) {
        if (type != Program.Type.VERTEX) {
            return source;
        }
        Optional<String> transformed = ClipPlaneShaders.vertex(name, String.join("", source));
        if (transformed.isEmpty()) {
            return source;
        }
        originals.put(shader, source);
        return List.of(transformed.get());
    }

    /**
     * Inspects a compile status; when a patched shader failed, recompiles its original source and returns that status,
     * so a third-party shader the patch cannot handle still loads.
     */
    public static int compiled(int shader, int status) {
        List<String> original = originals.remove(shader);
        if (original == null) {
            return status;
        }
        if (status != 0) {
            if (loading) {
                patched++;
            }
            return status;
        }
        failed++;
        LOGGER.warn("Portal clip plane patch broke a vertex shader; compiling it unpatched: {}", GL20C.glGetShaderInfoLog(shader, 4096).trim());
        GL20C.glShaderSource(shader, String.join("", original));
        GL20C.glCompileShader(shader);
        return GL20C.glGetShaderi(shader, GL20C.GL_COMPILE_STATUS);
    }
}
