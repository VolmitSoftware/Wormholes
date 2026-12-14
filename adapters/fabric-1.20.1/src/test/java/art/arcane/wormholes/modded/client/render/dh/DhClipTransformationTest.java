package art.arcane.wormholes.modded.client.render.dh;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.*;

public class DhClipTransformationTest {
    private static final String SHADER = "#version 330 core\r\n#extension GL_ARB_draw_instanced : enable\r\n"
        + "void main(void) { if (false) return; gl_Position = vec4(0.0); }\r\n";

    @Test
    public void bothLoadersAndShaderPacksClipTerrainOnlyOnce() {
        for (String path : List.of("shaders/standard.vert", "assets/distanthorizons/shaders/terrain/gl/vert.vert",
            "assets/distanthorizons/shaders/generic/gl/instanced/vert.vert")) {
            String result = DhClipTransformation.transform(path, SHADER);
            assertEquals(DhClipTransformation.vertex(SHADER), result);
            assertTrue(result.indexOf("uniform vec4 WormholesDhNearPlane;") > result.indexOf("#extension"));
            assertTrue(result.contains("gl_ClipDistance[0] = dot(gl_Position, WormholesClipPlane)"));
            assertTrue(result.contains("gl_ClipDistance[1] = dot(gl_Position, WormholesDhNearPlane)"));
            assertTrue(result.indexOf("wormholes_main();") < result.indexOf("gl_ClipDistance[0]"));
            assertSame(result, DhClipTransformation.transform(path, result));
        }
    }

    @Test
    public void leavesNonVertexAndIncompatibleSourcesUntouched() {
        assertNull(DhClipTransformation.transform("missing.vert", null));
        assertSame(SHADER, DhClipTransformation.transform("shaders/terrain.frag", SHADER));
        for (String source : List.of("", SHADER + "void main() {}", SHADER + "uniform vec4 WormholesDhNearPlane;",
            SHADER + "uniform vec4 WormholesClipPlane;", SHADER + "float gl_ClipDistance[2];")) {
            assertSame(source, DhClipTransformation.vertex(source));
        }
    }
}
