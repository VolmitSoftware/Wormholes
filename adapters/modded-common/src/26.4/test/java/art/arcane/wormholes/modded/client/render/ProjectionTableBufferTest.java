package art.arcane.wormholes.modded.client.render;

import art.arcane.optics.render.table.ProjectionTable;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class ProjectionTableBufferTest {
    @Test
    public void capacityGrowsByDoublingToFitTheRowsWithoutAFixedCap() {
        assertEquals(1, ProjectionTableBuffer.capacity(0, 0, Integer.MAX_VALUE));
        assertEquals(1, ProjectionTableBuffer.capacity(0, 1, Integer.MAX_VALUE));
        assertEquals(4, ProjectionTableBuffer.capacity(4, 3, Integer.MAX_VALUE));
        assertEquals(8, ProjectionTableBuffer.capacity(4, 5, Integer.MAX_VALUE));
        assertEquals(100, ProjectionTableBuffer.capacity(4, 100, Integer.MAX_VALUE));
        int capacity = 0;
        for (int rows = 1; rows <= 1_000_000; rows = rows * 3 + 1) {
            int grown = ProjectionTableBuffer.capacity(capacity, rows, Integer.MAX_VALUE);
            assertTrue(grown >= rows);
            assertTrue(grown >= capacity);
            capacity = grown;
        }
    }

    @Test
    public void capacityStopsAtTheDevicesTexelBufferLimit() {
        int limit = ProjectionTableBuffer.maxRows(65_536);
        assertEquals(65_536 / ProjectionTable.ROW_TEXELS, limit);
        assertEquals(limit, ProjectionTableBuffer.capacity(limit - 10, limit - 5, limit));
        assertTrue(ProjectionTableBuffer.fits(limit, 65_536));
        assertTrue(!ProjectionTableBuffer.fits(limit + 1, 65_536));
        assertEquals(Integer.MAX_VALUE / ProjectionTable.ROW_TEXELS, ProjectionTableBuffer.maxRows(Integer.MAX_VALUE));
    }

    @Test
    public void theDrawConstantCarriesTheRow() {
        java.nio.ByteBuffer constant = java.nio.ByteBuffer.allocateDirect(ProjectionTableBuffer.DRAW_CONSTANT_BYTES)
            .order(java.nio.ByteOrder.nativeOrder());
        ProjectionTableBuffer.drawConstant(constant, 37);
        assertEquals(0, constant.position());
        assertEquals(ProjectionTableBuffer.DRAW_CONSTANT_BYTES, constant.remaining());
        assertEquals(37, constant.getInt(0));
    }
}
