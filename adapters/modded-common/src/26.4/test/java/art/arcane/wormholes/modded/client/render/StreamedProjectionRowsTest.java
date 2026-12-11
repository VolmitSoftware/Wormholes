package art.arcane.wormholes.modded.client.render;

import art.arcane.optics.render.table.ProjectionAffine;
import art.arcane.optics.render.table.ProjectionRow;
import art.arcane.optics.render.table.ProjectionTable;
import art.arcane.optics.render.table.ProjectionTablePacker;
import art.arcane.optics.render.table.ProjectionTexel;
import org.joml.Matrix4d;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector4f;
import org.junit.Test;

import java.nio.FloatBuffer;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class StreamedProjectionRowsTest {
    private static final double TOLERANCE = 1.0E-4D;
    private static final Vector3d ROOT_EYE = new Vector3d(1012.25D, 71.62D, -3305.5D);

    @Test
    public void theFrameMapsContentAroundTheContentEyeToTheRootAroundTheRootEye() {
        for (Matrix4d contentToRoot : spaces()) {
            ProjectionRow row = row(contentToRoot, new Vector4f(0.0f, 0.0f, 1.0f, -2.0f), new Vector4f());
            Vector3d contentEye = contentToRoot.invert(new Matrix4d()).transformPosition(new Vector3d(ROOT_EYE));
            assertEquals(contentEye.x, row.eye().position().x(), 1.0E-9D);
            assertEquals(contentEye.y, row.eye().position().y(), 1.0E-9D);
            assertEquals(contentEye.z, row.eye().position().z(), 1.0E-9D);
            double[] actual = new double[3];
            for (double[] offset : new double[][] {{0, 0, 0}, {1, 0, 0}, {0, 1, 0}, {0, 0, 1}, {12.5, -7.25, 40}}) {
                Vector3d expected = contentToRoot.transformPosition(new Vector3d(contentEye).add(offset[0], offset[1], offset[2])).sub(ROOT_EYE);
                row.frame().pointInto(offset[0], offset[1], offset[2], actual);
                assertEquals(expected.x, actual[0], TOLERANCE);
                assertEquals(expected.y, actual[1], TOLERANCE);
                assertEquals(expected.z, actual[2], TOLERANCE);
            }
        }
    }

    @Test
    public void theViewClipIsCarriedBitExactAndTheRootClipCutsTheSamePoints() {
        for (Matrix4d contentToRoot : spaces()) {
            Vector4f viewClip = new Vector4f(0.0f, 0.0f, -1.0f, 3.375f);
            ProjectionRow row = row(contentToRoot, viewClip, new Vector4f());
            assertEquals(Float.floatToRawIntBits(viewClip.x), Float.floatToRawIntBits(row.viewClip().x()));
            assertEquals(Float.floatToRawIntBits(viewClip.z), Float.floatToRawIntBits(row.viewClip().z()));
            assertEquals(Float.floatToRawIntBits(viewClip.w), Float.floatToRawIntBits(row.viewClip().w()));
            double[] root = new double[3];
            for (double[] offset : new double[][] {{0, 0, 0}, {0, 0, 3.375}, {4, -2, 9}, {-6, 5, -1}}) {
                row.frame().pointInto(offset[0], offset[1], offset[2], root);
                double content = row.viewClip().plane(offset[0], offset[1], offset[2]);
                assertEquals(content, row.clip().plane(root[0], root[1], root[2]), TOLERANCE * Math.max(1.0D, Math.abs(content)));
            }
            assertTrue(row.clip().plane(0.0D, 0.0D, 0.0D) > 0.0D);
        }
    }

    @Test
    public void scalarFieldsLandWhereTheShadersReadThem() {
        Matrix4f depthToRoot = new Matrix4f().perspective(1.2f, 1.6f, 0.05f, 512.0f).invert().mul(new Matrix4f().translate(0.5f, 0.0f, 0.25f));
        Matrix4f shadeTransform = new Matrix4f().rotateY(0.5f).setTranslation(3.0f, -2.0f, 1.5f);
        Vector4f apertureClip = new Vector4f(0.25f, -0.5f, 0.75f, 12.5f);
        ProjectionRow row = StreamedProjectionRows.row(2, 1, 41, 3, new Matrix4d(), new Vector3d(ROOT_EYE), new Vector3d(ROOT_EYE),
            new Vector4f(1.0f, 0.0f, 0.0f, 0.5f), apertureClip, new PortalViewport(10, 20, 640, 360), false, depthToRoot,
            StreamedProjectionRows.shade(0, -1.0f, 0, shadeTransform),
            new ProjectionRow.Fog(new ProjectionRow.Vector(0.1f, 0.2f, 0.3f, 1.0f), 8.0f, 96.0f, 120.0f, 160.0f, 200.0f, 240.0f),
            new ProjectionRow.Feather(0.4f, 0.5f, 0.6f, 0.25f));
        assertEquals(2, row.parent());
        assertEquals(1, row.depth());
        assertEquals(41, row.projectionId());
        assertEquals(3, row.lightmapSlot());
        assertEquals(new ProjectionRow.Viewport(10, 20, 640, 360), row.viewport());
        assertEquals(0.5f, row.depthTransform().scale(), 0.0f);
        assertEquals(0.5f, row.depthTransform().offset(), 0.0f);
        float[] columns = depthToRoot.get(new float[16]);
        for (int index = 0; index < 16; index++) {
            assertEquals(Float.floatToRawIntBits(columns[index]), Float.floatToRawIntBits(row.depthTransform().toRoot().get(index / 4, index % 4)));
        }
        for (int r = 0; r < 3; r++) {
            for (int c = 0; c < 4; c++) {
                assertEquals(shadeTransform.get(c, r), row.shade().transform().get(r, c), 0.0f);
            }
        }
        assertEquals(-1.0f, row.shade().determinant(), 0.0f);
        assertEquals(new ProjectionRow.Vector(0.25f, -0.5f, 0.75f, 12.5f), row.apertureClip());
        assertEquals(0.25f, row.feather().width(), 0.0f);
        ProjectionRow zeroToOne = StreamedProjectionRows.row(ProjectionTable.NO_PARENT, 0, 1, 0, new Matrix4d(), new Vector3d(ROOT_EYE),
            new Vector3d(ROOT_EYE), new Vector4f(), new Vector4f(), new PortalViewport(0, 0, 1, 1), true, new Matrix4f(),
            StreamedProjectionRows.shade(0, 1.0f, 0, new Matrix4f()), ProjectionRow.Fog.NONE, ProjectionRow.Feather.NONE);
        assertEquals(1.0f, zeroToOne.depthTransform().scale(), 0.0f);
        assertEquals(0.0f, zeroToOne.depthTransform().offset(), 0.0f);
        assertEquals(ProjectionAffine.IDENTITY, zeroToOne.shade().transform());
    }

    @Test
    public void builtRowsPackIntoATableThatDecodesToThem() {
        List<Matrix4d> spaces = spaces();
        ProjectionRow root = row(spaces.get(0), new Vector4f(0.0f, 0.0f, 1.0f, -2.0f), new Vector4f());
        ProjectionRow child = StreamedProjectionRows.row(0, 1, 9, 1, spaces.get(1), new Vector3d(ROOT_EYE),
            spaces.get(1).invert(new Matrix4d()).transformPosition(new Vector3d(ROOT_EYE)), new Vector4f(0.0f, 1.0f, 0.0f, -1.0f),
            new Vector4f(0.0f, 0.0f, 1.0f, -4.0f), new PortalViewport(1, 2, 3, 4), true, new Matrix4f(),
            StreamedProjectionRows.shade(0, 1.0f, 0, new Matrix4f()), ProjectionRow.Fog.NONE, ProjectionRow.Feather.NONE);
        List<ProjectionRow> rows = List.of(root, child);
        FloatBuffer table = FloatBuffer.allocate(ProjectionTable.floats(rows.size()));
        ProjectionTablePacker.pack(rows, table);
        assertEquals(root, ProjectionTablePacker.decode(table, 0));
        assertEquals(child, ProjectionTablePacker.decode(table, 1));
        assertEquals(-4.0f, table.get(ProjectionTable.ROW_FLOATS + ProjectionTexel.APERTURE_CLIP.offset() * 4 + 3), 0.0f);
    }

    private static ProjectionRow row(Matrix4d contentToRoot, Vector4f viewClip, Vector4f apertureClip) {
        Vector3d contentEye = contentToRoot.invert(new Matrix4d()).transformPosition(new Vector3d(ROOT_EYE));
        return StreamedProjectionRows.row(ProjectionTable.NO_PARENT, 0, 7, 0, contentToRoot, new Vector3d(ROOT_EYE), contentEye, viewClip,
            apertureClip, new PortalViewport(0, 0, 854, 480), true, new Matrix4f(), StreamedProjectionRows.shade(0, 1.0f, 0, new Matrix4f()),
            ProjectionRow.Fog.NONE, ProjectionRow.Feather.NONE);
    }

    /** Same-level, translated, rotated, scaled and reflected content spaces. */
    private static List<Matrix4d> spaces() {
        return List.of(new Matrix4d(),
            new Matrix4d().translate(-3072.0D, 12.0D, 4096.0D),
            new Matrix4d().translate(500.0D, 0.0D, -200.0D).rotateY(Math.PI / 2.0D),
            new Matrix4d().translate(64.0D, 70.0D, 64.0D).scale(0.5D).translate(-64.0D, -70.0D, -64.0D),
            new Matrix4d().translate(10.0D, 0.0D, 0.0D).scale(-1.0D, 1.0D, 1.0D).rotateY(0.3D));
    }
}
