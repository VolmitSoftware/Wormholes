package art.arcane.wormholes.modded.client.render.sodium;

import art.arcane.wormholes.modded.client.render.stencil.ClipPlaneShaders;
import com.mojang.logging.LogUtils;
import me.jellysquid.mods.sodium.client.gl.shader.GlProgram;
import me.jellysquid.mods.sodium.client.gl.shader.uniform.GlUniformFloat4v;
import me.jellysquid.mods.sodium.client.render.chunk.shader.ShaderBindingContext;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL20C;
import org.slf4j.Logger;

import java.util.Optional;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

/** Adds the destination plane to the vertex shader that Sodium draws every terrain pass with. */
public final class SodiumClipBlock {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final ResourceLocation TERRAIN = new ResourceLocation("sodium", "blocks/block_layer_opaque.vsh");
    private static final Pattern ENTRY = Pattern.compile("\\bvoid\\s+(main)\\s*\\(\\s*(?:void\\s*)?\\)");
    private static final String SODIUM_ENTRY = "wormholes_sodiumTerrain";
    private static final String CLIPPED_ENTRY = """

        uniform vec4 %1$s;

        void main() {
            %2$s();
            gl_ClipDistance[0] = dot(gl_Position, %1$s);
        }
        """.formatted(ClipPlaneShaders.CLIP_PLANE, SODIUM_ENTRY);
    private static boolean ready;

    private SodiumClipBlock() {
    }

    /** Whether a linked terrain program takes the plane. */
    public static boolean ready() {
        return ready;
    }

    public static String extend(ResourceLocation name, String source) {
        if (!TERRAIN.equals(name)) {
            return source;
        }
        Optional<String> extended = withPlane(source);
        if (extended.isEmpty()) {
            LOGGER.warn("Portal views render without Sodium terrain clipping: {} cannot be extended", name);
        }
        return extended.orElse(source);
    }

    static Optional<String> withPlane(String source) {
        if (source.contains("gl_ClipDistance") || source.contains(ClipPlaneShaders.CLIP_PLANE)) {
            return Optional.empty();
        }
        MatchResult[] entries = ENTRY.matcher(source).results().toArray(MatchResult[]::new);
        if (entries.length != 1) {
            return Optional.empty();
        }
        MatchResult entry = entries[0];
        return Optional.of(source.substring(0, entry.start(1)) + SODIUM_ENTRY + source.substring(entry.end(1)) + CLIPPED_ENTRY);
    }

    /** Null when the program has no plane, which is normal with a shader pack: Iris and Oculus replace the program. */
    public static @Nullable GlUniformFloat4v bind(ShaderBindingContext context) {
        if (!(context instanceof GlProgram<?> program)) {
            return null;
        }
        int location = GL20C.glGetUniformLocation(program.handle(), ClipPlaneShaders.CLIP_PLANE);
        if (location < 0) {
            return null;
        }
        ready = true;
        return new GlUniformFloat4v(location);
    }
}
