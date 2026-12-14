import art.arcane.wormholes.test.PortalShaderSources;
import com.mojang.renderpearl.api.pipeline.SpvModule;
import com.mojang.renderpearl.backend.opengl.GlPipelineRecompiler;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.lwjgl.opengl.GL;
import org.lwjgl.system.MemoryStack;
import static org.lwjgl.opengl.CGL.*;
import static org.lwjgl.opengl.GL33C.*;

/** Link packaged shaders and check the rendered image without creating a drawable window. */
public final class GlCheck {
    private final String version;
    private final ClassLoader resources;
    private int programs;
    private int samples;

    GlCheck(String version, ClassLoader resources) {
        if (!List.of("1.20.1", "26.1.2", "26.2", "26.3", "26.4").contains(version)) {
            throw new IllegalArgumentException("Unsupported Minecraft version " + version);
        }
        this.version = version;
        this.resources = resources;
    }

    private static void check(int code) {
        if (code != 0) throw new IllegalStateException("CGL " + code);
    }

    public static void main(String[] args) throws Exception {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var format = stack.callocPointer(1);
            var context = stack.callocPointer(1);
            check(CGLChoosePixelFormat(new int[] {kCGLPFAOpenGLProfile, kCGLOGLPVersion_3_2_Core, kCGLPFAAccelerated,
                kCGLPFAAllowOfflineRenderers, 0}, format, new int[1]));
            try {
                check(CGLCreateContext(format.get(0), 0, context));
            } finally {
                check(CGLDestroyPixelFormat(format.get(0)));
            }
            try {
                check(CGLSetCurrentContext(context.get(0)));
                GL.createCapabilities();
                System.out.println(glGetString(GL_RENDERER) + " OpenGL " + glGetString(GL_VERSION));
                if (args.length == 0 || args.length % 3 != 0) {
                    throw new IllegalArgumentException("Expected triples of Minecraft version, client jar, Wormholes jar");
                }
                for (int i = 0; i < args.length; i += 3) {
                    URL[] jars = {Path.of(args[i + 1]).toUri().toURL(), Path.of(args[i + 2]).toUri().toURL()};
                    try (var assets = new URLClassLoader(jars, null)) {
                        GlCheck check = new GlCheck(args[i], assets);
                        check.run();
                        System.out.println(args[i + 2] + " linked " + check.programs + " samples " + check.samples);
                    }
                }
            } finally {
                GL.setCapabilities(null);
                check(CGLSetCurrentContext(0));
                check(CGLDestroyContext(context.get(0)));
            }
        }
    }

    private static final Pattern BINDING = Pattern.compile("(?:layout[(]std140[)] +)?uniform +(sampler\\w+ +)?(\\w+)");
    private static final GlPipelineRecompiler RECOMPILER = new GlPipelineRecompiler(null, null, false, false);

    private String source(String shader, boolean vertex, String defines, Map<String, Integer> slots) throws Exception {
        String path = shader.equals("screentriangle") ? "assets/minecraft/shaders/core/screentriangle"
            : "assets/wormholes/shaders/core/portal_" + shader;
        String text = PortalShaderSources.load(resources, path + (vertex ? ".vsh" : ".fsh"));
        if (version.equals("1.20.1")) return text;
        if (version.equals("26.1.2")) defines += "\n#define PORTAL_DEPTH_FORWARD\n";
        if (version.equals("26.1.2") || version.equals("26.2")) {
            return text.replace("#version 330", "#version 330\n#define WORMHOLES_DEPTH_IS_ZERO_TO_ONE 0\n" + defines);
        }
        text = text.replace("#version 330", "#version 330\n#extension GL_ARB_shading_language_420pack : require\n#define WORMHOLES_DEPTH_IS_ZERO_TO_ONE 0\n" + defines);
        // Use one slot per resource name across both stages.
        text = BINDING.matcher(text).replaceAll(m -> {
            if (m.group(1) == null && !m.group().startsWith("layout")) return m.group();
            int slot = slots.computeIfAbsent(m.group(2), k -> slots.size());
            return "layout(binding=" + slot + ") " + m.group();
        });
        return PortalShaderSources.compile(shader, vertex, text, module -> {
            var translate = GlPipelineRecompiler.class.getDeclaredMethod("decompileShader", SpvModule.class);
            translate.setAccessible(true);
            return (String)translate.invoke(RECOMPILER, module);
        });
    }

    private int stage(String shader, boolean vertex, String defines, Map<String, Integer> slots) throws Exception {
        String src = source(shader, vertex, defines, slots);
        int handle = glCreateShader(vertex ? GL_VERTEX_SHADER : GL_FRAGMENT_SHADER);
        glShaderSource(handle, src);
        glCompileShader(handle);
        if (glGetShaderi(handle, GL_COMPILE_STATUS) == GL_FALSE) {
            throw new AssertionError(shader + " " + defines + "\n" + glGetShaderInfoLog(handle) + "\n" + src);
        }
        return handle;
    }

    private int link(String vs, String fs, String defines, Map<String, Integer> slots) throws Exception {
        int vertex = stage(vs, true, defines, slots);
        int fragment = stage(fs, false, defines, slots);
        int program = glCreateProgram();
        glAttachShader(program, vertex);
        glAttachShader(program, fragment);
        glDeleteShader(vertex);
        glDeleteShader(fragment);
        if (version.equals("1.20.1")) glBindAttribLocation(program, 0, "Position");
        glLinkProgram(program);
        if (glGetProgrami(program, GL_LINK_STATUS) == GL_FALSE) {
            throw new AssertionError(vs + " / " + fs + " " + defines + "\n" + glGetProgramInfoLog(program));
        }
        programs++;
        return program;
    }

    private void probe(String vs, String fs, String... flags) throws Exception {
        StringBuilder defines = new StringBuilder();
        for (String flag : flags) defines.append("#define ").append(flag).append('\n');
        Map<String, Integer> slots = new HashMap<>();
        int program = link(vs, fs, defines.toString(), slots);
        boolean history = List.of(flags).contains("PORTAL_HISTORY");
        if (history || fs.equals("composite") && (flags.length == 0 || List.of(flags).contains("PORTAL_DIRECT"))) {
            try (var target = new GlRaster()) {
                samples += target.test(program, slots, version.equals("1.20.1"), history);
            }
        }
        glDeleteProgram(program);
    }

    private void run() throws Exception {
        probe("block", "block");
        probe("composite", "composite");
        probe("layer", "layer");
        if (version.equals("1.20.1")) {
            probe("composite_shape", "composite_shape");
            probe("composite_shape", "feather");
            probe("lod_occluder", "lod_occluder");
            return;
        }
        probe("block", "block", "ALPHA_CUTOUT 0.1");
        probe("composite", "composite", "PORTAL_SHAPE");
        probe("composite", "feather", "PORTAL_SHAPE");
        probe("stencil_aperture", "stencil_aperture");
        probe("stencil_fill", "stencil_fill");
        probe("stencil_aperture", "coating", "PORTAL_STENCIL", "PORTAL_COATING");
        probe("composite", "coating", "PORTAL_COATING");
        probe("composite", "surface", "PORTAL_SURFACE");
        probe("layer", "surface_resolve");
        if (version.equals("26.1.2") || version.equals("26.2")) return;
        probe("block", "block", "USE_RGSS");
        probe("composite", "view_depth");
        probe("layer", "depth_publish");
        probe("layer", "scene_depth");
        probe("shadow", "shadow", "ALPHA_CUTOUT 0.1");
        probe("sky", "sky");
        if (!version.equals("26.4")) return;
        probe("stencil_aperture", "stencil_aperture", "PORTAL_HISTORY");
        probe("composite", "composite", "PORTAL_MOTION");
        probe("composite", "composite", "PORTAL_DIRECT");
        probe("composite", "view_depth", "DIRECT_DEPTH");
        probe("screentriangle", "pack_depth");
        probe("screentriangle", "pack_scene");
        probe("screentriangle", "pack_scene_depth");
        probe("screentriangle", "pack_scene", "PLACED");
        probe("screentriangle", "pack_depth", "PACK_REGION_PROBE");
    }
}
