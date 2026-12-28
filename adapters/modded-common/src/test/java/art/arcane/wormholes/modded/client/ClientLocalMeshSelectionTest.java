package art.arcane.wormholes.modded.client;

import art.arcane.optics.math.Vec3d;
import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.wormholes.modded.client.render.PortalEnvironmentTest;
import art.arcane.optics.stream.EnvironmentState;
import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.optics.math.Face;
import art.arcane.optics.frame.OpticTransform;
import art.arcane.optics.frame.AxisPermutation;
import art.arcane.optics.shape.ShapeDescriptor;
import art.arcane.optics.portal.PortalPose;
import art.arcane.optics.stream.ViewStreamMessage;
import art.arcane.optics.transform.Quaternion;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class ClientLocalMeshSelectionTest extends MinecraftTestBase {
    private static final String OVERWORLD = "minecraft:overworld";
    private static final String NETHER = "minecraft:the_nether";

    @Test
    public void movedMeshKeepsTheSourceEyeUntilTheFrustumTransformsIt() {
        ClientViewSession session = mock(ClientViewSession.class);
        var geometry = ClientViewHarness.geometry();
        var portal = new ClientPortal(1, geometry, 1, 0);
        var base = PortalPose.of(geometry);
        var eye = new Vec3d(2.75, 65.6, 13.75);
        for (int degrees = 0; degrees < 360; degrees += 3) {
            var rotation = Quaternion.axisAngleDegrees(Vec3d.UNIT_Y, degrees)
                .multiply(Quaternion.axisAngleDegrees(Vec3d.UNIT_X, degrees * 3));
            var moved = new PortalPose(new Vec3d(179.58, 102.31, -88.82), rotation, base.width(), base.height());
            var affine = new ViewStreamMessage.PortalAffine(1, degrees + 1, moved.affine(), moved.toward(base, 1), geometry.shape());
            when(session.affine(1)).thenReturn(affine);
            Vec3d worldEye = base.toward(moved, 1).point(eye);
            Vec3d planned = ClientMeshEye.source(session, portal, worldEye, OVERWORLD);
            assertEquals(worldEye, planned);
        }
    }

    @Test
    public void aNestedEyeUsesTheExactParentPoseInsteadOfItsCardinalSectionGrid() {
        var session = mock(ClientViewSession.class);
        ClientPortal parent = portal(1, 0);
        ClientPortal child = portal(2, 1);
        when(session.portal(1)).thenReturn(parent);
        when(session.environment(1)).thenReturn(PortalEnvironmentTest.environment(OpticTransform.IDENTITY));
        var source = new PortalPose(new Vec3d(9, 70, 5), Quaternion.IDENTITY, 3, 5);
        var exit = new PortalPose(new Vec3d(-112, 80, 4096), Quaternion.axisAngleDegrees(Vec3d.UNIT_Y, 37), 3, 5);
        var travel = source.toward(exit, 1.5);
        var sample = new ViewStreamMessage.PortalAffine(1, 1, source.affine(), travel, ShapeDescriptor.FULL);
        when(session.affine(1)).thenReturn(sample);
        var eye = new Vec3d(9.8, 70, 12);
        assertEquals(travel.point(eye), ClientMeshEye.source(session, child, eye, OVERWORLD));
    }

    @Test
    public void aScaledParentCarriesTheEyeAboutItsOwnPlaneCenter() {
        var session = mock(ClientViewSession.class);
        var geometry = ClientViewHarness.geometry();
        var parent = new ClientPortal(1, geometry, 1, 0);
        var child = portal(2, 1);
        var transform = OpticTransform.translation(73, -13, 17);
        when(session.portal(1)).thenReturn(parent);
        when(session.environment(1)).thenReturn(PortalEnvironmentTest.environment(transform).withScale(2));
        Vec3d center = geometry.planeCenter();
        Vec3d offset = new Vec3d(3, -6, 4);
        assertEquals(transform.inverse().point(center.add(offset)),
            ClientMeshEye.source(session, child, center.add(offset.multiply(2)), OVERWORLD));
    }

    @Test
    public void returnViewOfTheCurrentLevelCarriesTheEyeOntoTheSideItIsSeenFrom() {
        ClientViewSession session = mock(ClientViewSession.class);
        ApertureDescriptor geometry = new ApertureDescriptor(0, 64, 0, Face.S.ordinal(), true, 0, false, 1, 1,
            new long[] {1}, ShapeDescriptor.FULL, 0, 0, 0, 16, 0, 0, 0, 0, 0, 0, 0, 0.0D, 0, 1L, List.of());
        ClientPortal root = mock(ClientPortal.class);
        when(root.portalKey()).thenReturn(1);
        when(root.geometry()).thenReturn(geometry);
        when(session.portal(1)).thenReturn(root);
        when(session.rootSourceWorld(1)).thenReturn(NETHER);
        OpticTransform transform = OpticTransform.translation(-100, 0, -50);
        when(session.environment(1)).thenReturn(PortalEnvironmentTest.environment(transform));
        Vec3d eye = new Vec3d(100.25, 65.5, 47.0);
        Vec3d carried = transform.point(eye);
        assertTrue(geometry.signedDistance(carried.x(), carried.y(), carried.z()) < 0.0D);

        Vec3d placed = ClientMeshEye.source(session, root, eye, OVERWORLD);

        assertEquals(carried.x(), placed.x(), 1.0E-9D);
        assertEquals(carried.y(), placed.y(), 1.0E-9D);
        assertEquals(Math.abs(geometry.signedDistance(carried.x(), carried.y(), carried.z())),
            geometry.signedDistance(placed.x(), placed.y(), placed.z()), 1.0E-9D);
        assertNull(ClientMeshEye.source(session, root, eye, "minecraft:the_end"));
        when(session.rootSourceWorld(1)).thenReturn(OVERWORLD);
        assertEquals(eye, ClientMeshEye.source(session, root, eye, OVERWORLD));
    }

    @Test
    public void rootSelectionUsesActualCameraPositionWithoutApplyingItsOwnDestinationTransform() {
        ClientViewSession session = mock(ClientViewSession.class);
        ClientPortal root = portal(1, 0);
        Vec3d eye = new Vec3d(4.5, 12.25, -3.75);
        assertEquals(eye, ClientMeshEye.source(session, root, eye, OVERWORLD));
    }

    @Test
    public void nestedSelectionReflectsTheEyeThroughItsParentOnly() {
        ClientViewSession session = mock(ClientViewSession.class);
        ClientPortal root = portal(1, 0);
        ClientPortal child = portal(2, 1);
        when(session.portal(1)).thenReturn(root);
        OpticTransform reflection = OpticTransform.of(AxisPermutation.of(Face.E, Face.U, Face.N), 0, 0, 10);
        EnvironmentState environment = PortalEnvironmentTest.environment(reflection);
        when(session.environment(1)).thenReturn(environment);
        assertEquals(new Vec3d(2.5, 3.25, -4.75),
            ClientMeshEye.source(session, child, new Vec3d(2.5, 3.25, 14.75), OVERWORLD));
    }

    @Test
    public void rotatedAndReflectedAncestorsApplyFromRootInwardAndTrackCameraMovement() {
        ClientViewSession session = mock(ClientViewSession.class);
        ClientPortal root = portal(1, 0);
        ClientPortal parent = portal(2, 1);
        ClientPortal child = portal(3, 2);
        when(session.portal(1)).thenReturn(root);
        when(session.portal(2)).thenReturn(parent);
        EnvironmentState rootEnvironment = PortalEnvironmentTest.environment(OpticTransform.of(AxisPermutation.of(Face.S, Face.U, Face.W), 100, 20, -50));
        EnvironmentState parentEnvironment = PortalEnvironmentTest.environment(OpticTransform.of(AxisPermutation.of(Face.W, Face.U, Face.S), 6, 0, 0));
        when(session.environment(1)).thenReturn(rootEnvironment);
        when(session.environment(2)).thenReturn(parentEnvironment);
        assertEquals(new Vec3d(2, 3, 4),
            ClientMeshEye.source(session, child, new Vec3d(96, 23, -46), OVERWORLD));
        assertEquals(new Vec3d(0, 4, 6),
            ClientMeshEye.source(session, child, new Vec3d(94, 24, -44), OVERWORLD));
    }

    @Test
    public void missingOrCyclicAncestryCannotSelectAnUnrelatedSourceFootprint() {
        ClientViewSession session = mock(ClientViewSession.class);
        ClientPortal child = portal(3, 2);
        Vec3d eye = new Vec3d(4, 5, 6);
        assertNull(ClientMeshEye.source(session, child, eye, OVERWORLD));
        ClientPortal parent = portal(2, 0);
        when(session.portal(2)).thenReturn(parent);
        assertNull(ClientMeshEye.source(session, child, eye, OVERWORLD));
        EnvironmentState environment = PortalEnvironmentTest.environment(OpticTransform.IDENTITY);
        when(session.environment(2)).thenReturn(environment);
        parent = portal(2, 3);
        when(session.portal(2)).thenReturn(parent);
        when(session.portal(3)).thenReturn(child);
        when(session.environment(3)).thenReturn(environment);
        assertNull(ClientMeshEye.source(session, child, eye, OVERWORLD));
    }

    private static ClientPortal portal(int key, int parent) {
        ClientPortal portal = mock(ClientPortal.class);
        ApertureDescriptor geometry = mock(ApertureDescriptor.class);
        when(portal.portalKey()).thenReturn(key);
        when(portal.geometry()).thenReturn(geometry);
        when(geometry.parentPortalKey()).thenReturn(parent);
        return portal;
    }
}
