package art.arcane.wormholes.modded.client.render;

import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class PortalMeshRegionsTest {
    @Test
    public void sectionsOfARegionShareItsOrigin() {
        assertEquals(0, PortalMeshRegions.region(0));
        assertEquals(0, PortalMeshRegions.region(31));
        assertEquals(1, PortalMeshRegions.region(32));
        assertEquals(-1, PortalMeshRegions.region(-1));
        assertEquals(-1, PortalMeshRegions.region(-32));
        assertEquals(-2, PortalMeshRegions.region(-33));
        assertEquals(512, PortalMeshRegions.originBlock(1));
        assertEquals(-512, PortalMeshRegions.originBlock(-1));
    }

    @Test
    public void sectionOffsetsStayInsideTheRegion() {
        for (int section = -100; section <= 100; section++) {
            int offset = PortalMeshRegions.sectionOffset(section);
            assertTrue(offset >= 0 && offset <= 496);
            assertEquals(section << 4, PortalMeshRegions.originBlock(PortalMeshRegions.region(section)) + offset);
        }
    }

    @Test
    public void translateMovesOnlyPositions() {
        int stride = 16;
        ByteBuffer vertices = ByteBuffer.allocate(2 * stride).order(ByteOrder.nativeOrder());
        vertices.putFloat(0, 1.0F).putFloat(4, 2.0F).putFloat(8, 3.0F).putInt(12, 0x11223344);
        vertices.putFloat(16, 15.5F).putFloat(20, 0.0F).putFloat(24, 16.0F).putInt(28, 0x55667788);

        PortalMeshRegions.translate(vertices, 2, stride, 496.0F, -16.0F, 32.0F);

        assertEquals(497.0F, vertices.getFloat(0), 0.0F);
        assertEquals(-14.0F, vertices.getFloat(4), 0.0F);
        assertEquals(35.0F, vertices.getFloat(8), 0.0F);
        assertEquals(0x11223344, vertices.getInt(12));
        assertEquals(511.5F, vertices.getFloat(16), 0.0F);
        assertEquals(-16.0F, vertices.getFloat(20), 0.0F);
        assertEquals(48.0F, vertices.getFloat(24), 0.0F);
        assertEquals(0x55667788, vertices.getInt(28));
        assertEquals(0, vertices.position());
    }
}
