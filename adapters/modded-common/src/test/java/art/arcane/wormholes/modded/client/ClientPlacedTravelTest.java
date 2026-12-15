package art.arcane.wormholes.modded.client;

import art.arcane.optics.crossing.GravityFrame;
import art.arcane.optics.math.Angles;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.portal.PortalPose;
import art.arcane.optics.shape.ShapeDescriptor;
import art.arcane.optics.stream.ViewStreamMessage.PortalAffine;
import art.arcane.optics.transform.Quaternion;
import art.arcane.wormholes.modded.MinecraftTestBase;
import net.minecraft.world.phys.Vec3;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class ClientPlacedTravelTest extends MinecraftTestBase {
    private static final PortalPose SOURCE = new PortalPose(new Vec3d(-211, 84, 74),
        Quaternion.axisAngleDegrees(new Vec3d(1, 3, -1).normalize(), 75), 3, 4);
    private static final PortalPose DESTINATION = new PortalPose(new Vec3d(124, 9, -957),
        Quaternion.axisAngleDegrees(new Vec3d(3, -7, 2).normalize(), -134), 6, 8);
    static final PortalAffine SAMPLE = new PortalAffine(1, 2, SOURCE.affine(), SOURCE.toward(DESTINATION, 2), ShapeDescriptor.FULL);

    @Test
    public void approachAndCameraUseTheActualPlaneAndExit() {
        Vec3 eye = ClientTravelMotion.position(SOURCE.point(0.25, 0.65).add(SOURCE.normal().multiply(2)));
        assertEquals(2, ClientPlacedTravel.distance(SAMPLE, eye), 1e-8);
        assertEquals(3, ClientPlacedTravel.distance(SAMPLE, ClientTravelMotion.position(SOURCE.point(2, 0.5))), 1e-8);
        assertEquals(0, ClientTravelMotion.vector(ClientPlacedTravel.camera(SAMPLE, eye))
            .distance(DESTINATION.point(0.25, 0.65).add(DESTINATION.normal().multiply(4))), 1e-8);
        var camera = ClientPlacedTravel.facing(SAMPLE, SeamlessTravelFixtures.begin(true), GravityFrame.WORLD, 54, -21);
        assertEquals(0, Angles.direction(camera.yaw(), camera.pitch()).distance(
            SAMPLE.sourceToDestination().vector(Angles.direction(54, -21)).normalize()), 1e-6);
    }

    @Test
    public void anAdjustedExitCarriesTheCapeAroundTheAcceptedFeet() {
        var from = SeamlessTravelFixtures.DESTINATION;
        var accepted = ClientPlacedTravel.accepted(SAMPLE, from, SeamlessTravelFixtures.accept(-0.5, -3));
        var carry = new ClientTravelMotion.Carry(1, 2, 3, 4, from.position().add(Vec3d.UNIT_X), from.position().add(Vec3d.UNIT_Y));
        var moved = carry.moved(from, accepted, SAMPLE.sourceToDestination());
        assertEquals(accepted.position().add(SAMPLE.sourceToDestination().vector(Vec3d.UNIT_X)), moved.cloak());
        assertEquals(accepted.position().add(SAMPLE.sourceToDestination().vector(Vec3d.UNIT_Y)), moved.previousCloak());
    }
}
