package art.arcane.wormholes.modded.client.render.sodium;

import art.arcane.wormholes.modded.client.render.stencil.ClipPlaneShaders;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SodiumClipBlockTest {
    private static final String GLOBALS = """
        layout(std140) uniform u_Globals {
            mat4 u_ProjectionMatrix;
            mat4 u_ModelViewMatrix;

            vec4 u_FogColor;
            vec2 u_EnvironmentFog;
            vec2 u_RenderFog;

            vec2 u_TexelSize;
            vec2 u_TexCoordShrink;

            float u_FadePeriodInv;
            bool u_UseRGSS;
        };""";

    @Test
    public void theClipPlaneIsAppendedAfterTheLastSodiumGlobal() {
        SodiumClipBlock.Extended extended = SodiumClipBlock.withPlane(GLOBALS).orElseThrow();
        String source = extended.source();
        String member = "vec4 " + ClipPlaneShaders.CLIP_PLANE + ";";
        assertTrue(source.indexOf("bool u_UseRGSS;") < source.indexOf(member));
        assertTrue(source.indexOf(member) < source.indexOf("};"));
        assertTrue(source.indexOf("#define " + ClipPlaneShaders.CLIP_PLANE_DEFINE + "\n") < source.indexOf("layout(std140)"));
        assertEquals(192, extended.planeOffset());
    }

    @Test
    public void thePlaneOffsetFollowsStd140Alignment() {
        assertEquals(16, offset("float a;"));
        assertEquals(16, offset("vec3 a;\n    float b;"));
        assertEquals(80, offset("mat4 a;\n    int b;"));
        assertEquals(64, offset("vec2 a;\n    mat3 b;"));
        assertEquals(32, offset("uint a; ivec4 b;"));
        assertEquals(16, offset("// leading note\n    vec2 a; // trailing note\n    uvec2 b;"));
    }

    @Test
    public void unknownMembersArraysAndMissingBlocksAreLeftAlone() {
        assertFalse(SodiumClipBlock.withPlane(block("sampler2D a;")).isPresent());
        assertFalse(SodiumClipBlock.withPlane(block("float a[4];")).isPresent());
        assertFalse(SodiumClipBlock.withPlane("uniform Other {\n    mat4 a;\n};").isPresent());
        assertFalse(SodiumClipBlock.withPlane(SodiumClipBlock.withPlane(GLOBALS).orElseThrow().source()).isPresent());
    }

    private static int offset(String members) {
        return SodiumClipBlock.withPlane(block(members)).orElseThrow().planeOffset();
    }

    private static String block(String members) {
        return "layout(std140) uniform u_Globals {\n    " + members + "\n};\n";
    }
}
