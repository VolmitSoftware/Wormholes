package art.arcane.wormholes.modded;

import art.arcane.wormholes.modded.client.render.stencil.ClipShaderTransformation;
import net.minecraft.gametest.framework.GameTestHelper;

public final class MinecraftClipShaderGameTest {
    private static final String EXTENDED = """
        #version 150
        #extension GL_ARB_explicit_attrib_location : enable
        #extension GL_ARB_shading_language_packing : enable

        in vec3 Position;
        uniform mat4 ProjMat;

        void main() {
            gl_Position = ProjMat * vec4(Position, 1.0);
        }
        """;

    private MinecraftClipShaderGameTest() {
    }

    public static void run(GameTestHelper helper) {
        String patched = ClipShaderTransformation.vertex("rendertype_solid", EXTENDED).orElseThrow();
        int uniform = patched.indexOf("uniform vec4 " + ClipShaderTransformation.CLIP_PLANE);
        helper.assertTrue(uniform > patched.lastIndexOf("#extension"), "Clip plane uniform was declared before an #extension directive");
        helper.assertTrue(patched.indexOf("#version 150") == 0, "Clip plane patch moved the #version directive");
        helper.assertTrue(patched.contains("gl_ClipDistance[0] = dot(gl_Position, " + ClipShaderTransformation.CLIP_PLANE + ");"),
            "Clip plane patch did not write the clip distance");
        helper.succeed();
    }
}
