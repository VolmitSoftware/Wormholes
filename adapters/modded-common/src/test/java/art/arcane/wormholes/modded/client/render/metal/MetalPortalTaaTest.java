package art.arcane.wormholes.modded.client.render.metal;

import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

import static org.junit.Assert.*;

public class MetalPortalTaaTest {
    private static final String RESOLVE = """
        half rescale = exposure.x;
        float zmax = max(max(z4.x, z4.y), max(z4.z, z4.w));
        uint leafCount = 0u;
        half4 s = cur.sample(texel, centre, int2(dx - 1, dy - 1));
        leafCount += uint(s.a > 1.5h);
        float4 v4 = float4(ndc, zmax, 1.0);
        float4 invWRow = row;
        o.depth = half4(half(vdNear), 1, 1, 1);
        if (view) debug = x; else debug = o.color.rgb;
        return o;
        """;

    @Test
    public void motionUsesTheSceneAndPostUsesTheAperture() {
        String adapted = MetalPortalTaa.rewrite(RESOLVE);
        assertTrue(adapted.contains("whPortalAlpha = s.a"));
        assertTrue(adapted.indexOf("z4 = float4(zmax)") < adapted.indexOf("float4 v4"));
        assertTrue(adapted.indexOf("o.depth.gba =") > adapted.indexOf("o.depth = half4"));
        assertFalse(adapted.contains("o.depth.r ="));
        assertSame(adapted, MetalPortalTaa.rewrite(adapted));
    }

    @Test
    public void directDepthLeavesTheForeignAndDistantTerrainRangesFree() {
        String adapted = MetalPortalTaa.rewrite(RESOLVE);
        assertTrue(adapted.contains("whPortalAlpha >= -1.75h && whPortalAlpha <= -0.25h"));
        assertTrue(adapted.indexOf("zmax = sqrtDepth * sqrtDepth") < adapted.indexOf("float4 v4"));
        for (float depth : new float[]{0, 0.0001f, 0.001f, 0.01f, 0.1f, 1}) {
            float encoded = -0.25f - 1.5f * (float) Math.sqrt(Math.sqrt(depth));
            float tag = Float.float16ToFloat(Float.floatToFloat16(encoded));
            float root = (-tag - .25f) / 1.5f;
            assertEquals(depth, root * root * root * root, depth * .005f);
        }
    }

    @Test
    public void unknownLayoutsStayUnmodified() {
        for (String missing : new String[]{"leafCount", "cur.sample", "zmax", "invWRow", "o.depth", "debug"}) {
            String source = RESOLVE.replace(missing, "changed");
            assertSame(source, MetalPortalTaa.rewrite(source));
        }
    }

    @Test
    public void cloudCoordinatesWrapAtTheConfiguredScaleEvenFarFromSpawn() {
        int start = 64;
        var data = ByteBuffer.allocate(start + 560).order(ByteOrder.LITTLE_ENDIAN);
        data.putFloat(start + 448, 1.5f);
        data.putFloat(start + 452, 1.25f);
        MetalDestinationClouds.writeCamera(data, start, 1_000_000.5, 102.25, -2_000_000.25, new double[]{3, -2, 5, -4, 0, 0});
        assertEquals(102.25, data.getFloat(start + 168), 0.001);
        assertEquals(1_000_003.5 - 91 * (16384.0 / 1.5), data.getFloat(start + 192), 0.001);
        assertEquals(-2_000_002.25 + 184 * (16384.0 / 1.5), data.getFloat(start + 196), 0.001);
        assertEquals(1_000_005.5 % 6144, data.getFloat(start + 200), 0.001);
        assertEquals(6144 - (2_000_004.25 % 6144), data.getFloat(start + 204), 0.001);
    }

    @Test
    public void distantCloudsFilterAllThreeAxesAndKeepChannelsSeparate() {
        byte[] front = new byte[16];
        byte[] back = new byte[16];
        Arrays.fill(back, (byte) 255);
        front[0] = 80;
        front[5] = 40;
        front[10] = 16;
        front[15] = 8;
        assertArrayEquals(new byte[] {(byte) 138, (byte) 133, (byte) 130, (byte) 129}, MetalCloudTextures.downsample(front, back, 2));
        assertArrayEquals(new byte[] {20, 10, 4, 2}, MetalCloudTextures.downsample(front, front, 2));
    }

    @Test
    public void bilinearFootprintsWrapInsideEachCloudSliceAtEveryMip() {
        int total = 0;
        for (int size = 64; size > 0; size /= 2) {
            byte[][] slices = new byte[size][size * size * 4];
            for (int z = 0; z < size; z++) {
                for (int i = 0; i < size * size; i++) {
                    slices[z][i * 4] = (byte) (z + i + (i / size) * 11);
                }
            }
            int pitch = size + 2;
            ByteBuffer atlas = ByteBuffer.allocate(MetalCloudTextures.ATLAS_SIZE * MetalCloudTextures.ATLAS_SIZE * 4);
            assertEquals(total, MetalCloudTextures.levelOffset(Integer.numberOfTrailingZeros(64 / size)));
            int height = MetalCloudTextures.packSlices(atlas, slices, size);
            assertEquals(height * 8 * pitch * 4, atlas.position());
            for (int z = 0; z < size; z++) {
                for (int y = -1; y <= size; y++) {
                    for (int x = -1; x <= size; x++) {
                        int row = z / 8 * pitch + y + 1;
                        int col = z % 8 * pitch + x + 1;
                        int wrapped = Math.floorMod(y, size) * size + Math.floorMod(x, size);
                        assertEquals(slices[z][wrapped * 4], atlas.get(4 * (row * 8 * pitch + col)));
                    }
                }
            }
            total += height;
        }
        assertEquals(MetalCloudTextures.ATLAS_HEIGHT, total);
    }
}
