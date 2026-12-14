package art.arcane.wormholes.test;

import com.mojang.renderpearl.api.pipeline.ShaderType;
import com.mojang.renderpearl.api.pipeline.SpvModule;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import static org.lwjgl.util.shaderc.Shaderc.*;

public final class PortalShaderSources {
    public interface Translator {
        String translate(SpvModule module) throws Exception;
    }

    private record Module(String name, ByteBuffer spv, ShaderType type) implements SpvModule {
        public String entryPoint() { return "main"; }
        public void close() {}
        public Reflection reflect() { throw new UnsupportedOperationException(); }
        public Reflection getReflectionInfoIfAvailable() { return null; }
    }

    private static final Pattern INCLUDE = Pattern.compile("#(?:include|moj_import) <(?:(\\w+):)?([^>]+)>");

    public static String load(ClassLoader resources, String path) {
        try (var stream = Objects.requireNonNull(resources.getResourceAsStream(path), path)) {
            String s = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            if (path.contains("/shaders/include/")) s = s.replaceFirst("^#version [0-9]+", "");
            return INCLUDE.matcher(s).replaceAll(m -> {
                String namespace = Objects.requireNonNullElse(m.group(1), "minecraft");
                return Matcher.quoteReplacement(load(resources, "assets/" + namespace + "/shaders/include/" + m.group(2)));
            });
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static String compile(String shader, boolean vertex, String src, Translator translator) throws Exception {
        long compiler = shaderc_compiler_initialize();
        long options = shaderc_compile_options_initialize();
        shaderc_compile_options_set_target_env(options, shaderc_target_env_vulkan, shaderc_env_version_vulkan_1_2);
        shaderc_compile_options_set_auto_bind_uniforms(options, true);
        shaderc_compile_options_set_generate_debug_info(options);
        long result = shaderc_compile_into_spv(compiler, src, vertex ? shaderc_vertex_shader : shaderc_fragment_shader, shader, "main", options);
        try {
            if (shaderc_result_get_compilation_status(result) != 0) {
                throw new IllegalStateException(shaderc_result_get_error_message(result));
            }
            var module = new Module(shader, shaderc_result_get_bytes(result).order(ByteOrder.nativeOrder()), vertex ? ShaderType.VERTEX : ShaderType.FRAGMENT);
            return translator.translate(module);
        } finally {
            shaderc_result_release(result);
            shaderc_compile_options_release(options);
            shaderc_compiler_release(compiler);
        }
    }
}
