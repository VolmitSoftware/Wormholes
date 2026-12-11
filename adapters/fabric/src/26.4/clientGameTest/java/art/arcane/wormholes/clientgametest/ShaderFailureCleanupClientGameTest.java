package art.arcane.wormholes.clientgametest;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.irisshaders.iris.opengl.GlShaderBindings;
import net.irisshaders.iris.pipeline.transform.PatchShaderType;
import net.irisshaders.iris.pipeline.transform.PatchedShader;
import net.irisshaders.iris.pipeline.transform.ShaderResourceLayout;
import org.lwjgl.opengl.GL20C;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

public final class ShaderFailureCleanupClientGameTest implements FabricClientGameTest {
    private static final String VERTEX = "#version 330 core\nvoid main() { gl_Position = vec4(0.0, 0.0, 0.0, 1.0); }";
    private static final String FRAGMENT = "#version 330 core\nout vec4 color; void main() { color = vec4(1.0); }";
    private static final String BROKEN = "#version 330 core\nvoid main() { this is invalid GLSL; }";
    private static final String LINK_VERTEX = "#version 330 core\nout vec3 wormholesTest_varying;"
        + " void main() { gl_Position = vec4(0.0, 0.0, 0.0, 1.0); wormholesTest_varying = vec3(1.0); }";
    private static final String LINK_FRAGMENT = "#version 330 core\nin vec4 wormholesTest_varying;"
        + " out vec4 color; void main() { color = wormholesTest_varying; }";

    @Override
    public void runTest(ClientGameTestContext context) {
        context.runOnClient(client -> {
            failure("wormholes_test_compile", VERTEX, BROKEN, "invalid fragment unexpectedly compiled");
            failure("wormholes_test_link", LINK_VERTEX, LINK_FRAGMENT, "mismatched stage interfaces unexpectedly linked");
            recover();
            System.out.println("Shader failure cleanup released every stage and program after compile and link failures, and recovered");
        });
    }

    private static void failure(String name, String vertex, String fragment, String unexpected) {
        ShaderAllocationTap.start();
        IllegalStateException failure = null;
        ShaderAllocationTap.Snapshot allocations;
        GlShaderBindings bindings = null;
        try {
            bindings = new GlShaderBindings(name, source(vertex, fragment));
            bindings.finishCompilation();
        } catch (IllegalStateException rejected) {
            failure = rejected;
        } finally {
            if (bindings != null) {
                bindings.close();
            }
            allocations = ShaderAllocationTap.stop();
        }
        assertTrue(failure != null, unexpected);
        assertTrue(allocations.shaders().size() == 2 && allocations.programs().size() == 1,
            "native allocation taps did not observe both stages and the failed program");
        assertReleased(allocations);
    }

    private static void recover() {
        ShaderAllocationTap.start();
        ShaderAllocationTap.Snapshot allocations;
        GlShaderBindings bindings = new GlShaderBindings("wormholes_test_recovery", source(VERTEX, FRAGMENT));
        try {
            bindings.finishCompilation();
            assertTrue(GL20C.glGetProgrami(bindings.program, GL20C.GL_LINK_STATUS) == GL20C.GL_TRUE,
                "Iris did not link a valid program after compilation failures");
        } finally {
            bindings.close();
            allocations = ShaderAllocationTap.stop();
        }
        assertReleased(allocations);
    }

    private static PatchedShader source(String vertex, String fragment) {
        Map<PatchShaderType, String> sources = new EnumMap<>(PatchShaderType.class);
        sources.put(PatchShaderType.VERTEX, vertex);
        sources.put(PatchShaderType.FRAGMENT, fragment);
        return new PatchedShader(sources, new ShaderResourceLayout(0, Map.of(), List.of()), null, null);
    }

    private static void assertReleased(ShaderAllocationTap.Snapshot allocations) {
        for (int shader : allocations.shaders()) {
            assertTrue(!GL20C.glIsShader(shader), "shader stage " + shader + " is still live");
        }
        for (int program : allocations.programs()) {
            assertTrue(!GL20C.glIsProgram(program), "program " + program + " is still live");
        }
    }

    private static void assertTrue(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
