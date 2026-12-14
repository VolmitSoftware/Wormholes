package art.arcane.wormholes.modded.client.render;

import art.arcane.optics.frame.OpticTransform;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.core.SectionPos;
import org.junit.Test;

import java.util.Random;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PortalCutGeometryTest {
    private static final double TOLERANCE = 1.0E-7D;

    @Test
    public void sliceThroughCellCentreIsTheFullSquare() {
        double[] polygon = new double[18];
        int count = PortalCutGeometry.slice(0.0D, 0.0D, 1.0D, -0.5D, 0.0D, 0.0D, 0.0D, 1.0D, 1.0D, 1.0D, polygon);

        assertEquals(4, count);
        assertEquals(1.0D, area(polygon, count, 0.0D, 0.0D, -1.0D), TOLERANCE);
        assertClosedOnPlane(polygon, count, 0.0D, 0.0D, 1.0D, -0.5D, 0.0D, 0.0D, 0.0D, 1.0D, 1.0D, 1.0D);
    }

    @Test
    public void diagonalSliceThroughCornerRegionIsATriangle() {
        double length = Math.sqrt(3.0D);
        double[] polygon = new double[18];
        int count = PortalCutGeometry.slice(1.0D / length, 1.0D / length, 1.0D / length, -0.5D / length, 0.0D, 0.0D, 0.0D, 1.0D, 1.0D, 1.0D, polygon);

        assertEquals(3, count);
        assertClosedOnPlane(polygon, count, 1.0D / length, 1.0D / length, 1.0D / length, -0.5D / length, 0.0D, 0.0D, 0.0D, 1.0D, 1.0D, 1.0D);
    }

    @Test
    public void diagonalSliceThroughCentreIsAHexagon() {
        double length = Math.sqrt(3.0D);
        double[] polygon = new double[18];
        int count = PortalCutGeometry.slice(1.0D / length, 1.0D / length, 1.0D / length, -1.5D / length, 0.0D, 0.0D, 0.0D, 1.0D, 1.0D, 1.0D, polygon);

        assertEquals(6, count);
        assertEquals(0.75D * Math.sqrt(3.0D), area(polygon, count, -1.0D / length, -1.0D / length, -1.0D / length), 1.0E-6D);
    }

    @Test
    public void planeOutsideTheBoxSlicesNothing() {
        double[] polygon = new double[18];

        assertEquals(0, PortalCutGeometry.slice(1.0D, 0.0D, 0.0D, -2.0D, 0.0D, 0.0D, 0.0D, 1.0D, 1.0D, 1.0D, polygon));
        assertEquals(0, PortalCutGeometry.slice(1.0D, 1.0D, 0.0D, 0.0D, 0.0D, 0.0D, 0.0D, 1.0D, 1.0D, 1.0D, polygon));
    }

    @Test
    public void slabSliceIsClippedToTheSlabHeight() {
        double[] polygon = new double[18];
        int count = PortalCutGeometry.slice(1.0D, 0.0D, 0.0D, -0.25D, 0.0D, 0.0D, 0.0D, 1.0D, 0.5D, 1.0D, polygon);

        assertEquals(4, count);
        assertEquals(0.5D, area(polygon, count, -1.0D, 0.0D, 0.0D), TOLERANCE);
    }

    @Test
    public void clipKeepsOnlyTheRangeAndTheWinding() {
        double[] polygon = new double[18];
        int count = PortalCutGeometry.slice(0.0D, 0.0D, 1.0D, -0.5D, 0.0D, 0.0D, 0.0D, 1.0D, 1.0D, 1.0D, polygon);
        double[] clipped = new double[30];
        int kept = PortalCutGeometry.clip(polygon, count, 0, 0.25D, 0.75D, clipped);
        double[] twice = new double[30];
        int rows = PortalCutGeometry.clip(clipped, kept, 1, 0.0D, 0.5D, twice);

        assertEquals(0.25D, area(twice, rows, 0.0D, 0.0D, -1.0D), TOLERANCE);
        for (int index = 0; index < rows; index++) {
            assertTrue(twice[index * 3] >= 0.25D - TOLERANCE && twice[index * 3] <= 0.75D + TOLERANCE);
            assertTrue(twice[index * 3 + 1] >= -TOLERANCE && twice[index * 3 + 1] <= 0.5D + TOLERANCE);
        }
    }

    @Test
    public void weightsReproduceThePointInsideAQuad() {
        double[] qs = {0.0D, 1.0D, 1.2D, -0.1D};
        double[] qt = {0.0D, 0.1D, 0.9D, 1.0D};
        double[] weights = new double[4];
        PortalCutGeometry.weights(qs, qt, 0.4D, 0.55D, weights);

        assertEquals(1.0D, weights[0] + weights[1] + weights[2] + weights[3], TOLERANCE);
        assertEquals(0.4D, dot(weights, qs), 1.0E-6D);
        assertEquals(0.55D, dot(weights, qt), 1.0E-6D);
    }

    @Test
    public void weightsAtCornersPickTheCorner() {
        double[] qs = {0.0D, 1.0D, 1.0D, 0.0D};
        double[] qt = {0.0D, 0.0D, 1.0D, 1.0D};
        double[] weights = new double[4];
        for (int corner = 0; corner < 4; corner++) {
            PortalCutGeometry.weights(qs, qt, qs[corner], qt[corner], weights);
            assertEquals(1.0D, weights[corner], 1.0E-6D);
        }
    }

    @Test
    public void randomPlanesSliceRandomBoxesIntoClosedConvexPolygonsOnThePlane() {
        Random random = new Random(0x5EC7105L);
        double[] polygon = new double[18];
        int sliced = 0;
        for (int sample = 0; sample < 2000; sample++) {
            double minX = random.nextDouble() * 0.5D;
            double minY = random.nextDouble() * 0.5D;
            double minZ = random.nextDouble() * 0.5D;
            double maxX = minX + 0.05D + random.nextDouble() * 0.5D;
            double maxY = minY + 0.05D + random.nextDouble() * 0.5D;
            double maxZ = minZ + 0.05D + random.nextDouble() * 0.5D;
            double nx = random.nextGaussian();
            double ny = random.nextGaussian();
            double nz = random.nextGaussian();
            double length = Math.sqrt(nx * nx + ny * ny + nz * nz);
            nx /= length;
            ny /= length;
            nz /= length;
            double px = minX + random.nextDouble() * (maxX - minX);
            double py = minY + random.nextDouble() * (maxY - minY);
            double pz = minZ + random.nextDouble() * (maxZ - minZ);
            double w = -(nx * px + ny * py + nz * pz);
            int count = PortalCutGeometry.slice(nx, ny, nz, w, minX, minY, minZ, maxX, maxY, maxZ, polygon);
            if (count == 0) {
                continue;
            }
            sliced++;
            assertTrue("vertices " + count, count >= 3 && count <= 6);
            assertClosedOnPlane(polygon, count, nx, ny, nz, w, minX, minY, minZ, maxX, maxY, maxZ);
            assertTrue(area(polygon, count, -nx, -ny, -nz) > 0.0D);
        }
        assertTrue("sliced " + sliced, sliced > 1900);
    }

    @Test
    public void cutCapsExactlyOneCellWhenThePlaneLiesOnABlockBoundary() {
        PortalCut cut = new PortalCut(1.0D, 0.0D, 0.0D, -4.0D, 0.0D, 0.0D, 0.0D, 16.0D, 16.0D, 16.0D);

        assertTrue(cut.crosses(4.0D, 0.0D, 0.0D, 1.0D, 1.0D, 1.0D));
        assertFalse(cut.crosses(3.0D, 0.0D, 0.0D, 1.0D, 1.0D, 1.0D));
        assertFalse(cut.crosses(5.0D, 0.0D, 0.0D, 1.0D, 1.0D, 1.0D));
    }

    @Test
    public void cutCapsTheCellAPlaneBisects() {
        PortalCut cut = new PortalCut(0.0D, 0.0D, 2.0D, -9.0D, 0.0D, 0.0D, 0.0D, 16.0D, 16.0D, 16.0D);

        assertTrue(cut.crosses(2.0D, 3.0D, 4.0D, 1.0D, 1.0D, 1.0D));
        assertFalse(cut.crosses(2.0D, 3.0D, 5.0D, 1.0D, 1.0D, 1.0D));
        assertFalse("outside the aperture box", cut.crosses(20.0D, 3.0D, 4.0D, 1.0D, 1.0D, 1.0D));
    }

    @Test
    public void cutListsOnlyTheSectionsThePlaneCrosses() {
        PortalCut cut = new PortalCut(1.0D, 0.0D, 0.0D, -20.0D, 0.0D, 0.0D, 0.0D, 40.0D, 20.0D, 10.0D);
        LongArrayList sections = cut.sections();

        assertEquals(2, sections.size());
        assertTrue(sections.contains(SectionPos.asLong(1, 0, 0)));
        assertTrue(sections.contains(SectionPos.asLong(1, 1, 0)));
    }

    @Test
    public void fractionalMeshOffsetsCanMoveACutAcrossASectionBoundary() {
        for (int boundary : new int[] {-32, -16, 0, 16, 32}) {
            for (double fraction : new double[] {-.5, -.375, -.125, .125, .375, .5}) {
                var transform = OpticTransform.of(OpticTransform.IDENTITY.permutation(), fraction, 0, 0);
                for (int side : new int[] {-1, 1}) {
                    double x = boundary + fraction * .5;
                    PortalCut cut = new PortalCut(side, 0, 0, -side * x, x - .01, 1, 1, x + .01, 3, 3);
                    double shift = fraction - transform.cellAligned().translationX();
                    int cell = (int) Math.floor(x - shift + side * PortalCut.OFFSET);
                    assertTrue(cut.inCells(transform).crosses(cell, 2, 2, 1, 1, 1));
                    assertEquals(LongArrayList.of(SectionPos.asLong(cell >> 4, 0, 0)), cut.sections(transform));
                }
            }
        }
    }

    @Test
    public void boundedCapScansRetainEveryCellIncludingExactEdgesAndOutsideSections() {
        Random random = new Random(177);
        for (int i = 0; i < 512; i++) {
            int bx = (random.nextInt(5) - 2) * 16;
            int by = (random.nextInt(5) - 2) * 16;
            int bz = (random.nextInt(5) - 2) * 16;
            double cx = bx + random.nextInt(24) - 4;
            double cy = by + random.nextInt(24) - 4;
            double cz = bz + random.nextInt(24) - 4;
            double extent = i % 3 == 0 ? 1 : random.nextDouble() * 11;
            double a = random.nextDouble() - .5;
            double b = random.nextDouble() - .5;
            double c = random.nextDouble() - .5;
            var cut = new PortalCut(a, b, c, -(a * cx + b * cy + c * cz),
                cx - extent, cy - extent, cz - extent, cx + extent, cy + extent, cz + extent);
            var range = cut.range(bx, by, bz);
            for (int y = 0; y < 16; y++) {
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        if (cut.crosses(bx + x, by + y, bz + z, 1, 1, 1)) {
                            assertTrue(range.minX() <= x && range.maxX() >= x);
                            assertTrue(range.minY() <= y && range.maxY() >= y);
                            assertTrue(range.minZ() <= z && range.maxZ() >= z);
                        }
                    }
                }
            }
        }
    }

    private static void assertClosedOnPlane(double[] polygon, int count, double nx, double ny, double nz, double w,
                                            double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        for (int index = 0; index < count; index++) {
            double x = polygon[index * 3];
            double y = polygon[index * 3 + 1];
            double z = polygon[index * 3 + 2];
            assertEquals(0.0D, nx * x + ny * y + nz * z + w, 1.0E-9D);
            assertTrue(x >= minX - TOLERANCE && x <= maxX + TOLERANCE);
            assertTrue(y >= minY - TOLERANCE && y <= maxY + TOLERANCE);
            assertTrue(z >= minZ - TOLERANCE && z <= maxZ + TOLERANCE);
        }
        for (int index = 0; index < count; index++) {
            int a = index;
            int b = (index + 1) % count;
            int c = (index + 2) % count;
            double ex = polygon[b * 3] - polygon[a * 3];
            double ey = polygon[b * 3 + 1] - polygon[a * 3 + 1];
            double ez = polygon[b * 3 + 2] - polygon[a * 3 + 2];
            double fx = polygon[c * 3] - polygon[b * 3];
            double fy = polygon[c * 3 + 1] - polygon[b * 3 + 1];
            double fz = polygon[c * 3 + 2] - polygon[b * 3 + 2];
            double turn = -nx * (ey * fz - ez * fy) - ny * (ez * fx - ex * fz) - nz * (ex * fy - ey * fx);
            assertTrue("convex counter-clockwise about -n, turn " + turn, turn >= -1.0E-9D);
        }
    }

    private static double area(double[] polygon, int count, double fx, double fy, double fz) {
        double sx = 0.0D;
        double sy = 0.0D;
        double sz = 0.0D;
        for (int index = 0; index < count; index++) {
            int next = (index + 1) % count;
            double ax = polygon[index * 3];
            double ay = polygon[index * 3 + 1];
            double az = polygon[index * 3 + 2];
            double bx = polygon[next * 3];
            double by = polygon[next * 3 + 1];
            double bz = polygon[next * 3 + 2];
            sx += ay * bz - az * by;
            sy += az * bx - ax * bz;
            sz += ax * by - ay * bx;
        }
        return 0.5D * (sx * fx + sy * fy + sz * fz);
    }

    private static double dot(double[] weights, double[] values) {
        return weights[0] * values[0] + weights[1] * values[1] + weights[2] * values[2] + weights[3] * values[3];
    }
}
