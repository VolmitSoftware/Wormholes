package art.arcane.wormholes.modded.client;

import art.arcane.optics.crossing.GravityFrame;
import art.arcane.optics.math.Angles;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.portal.PortalPose;
import art.arcane.optics.shape.ShapeDescriptor;
import art.arcane.optics.stream.ViewStreamMessage.PortalAffine;
import art.arcane.optics.transform.Quaternion;
import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.wormholes.modded.client.world.ClientWorldLoader;
import art.arcane.wormholes.network.client.TravelMessage;
import net.minecraft.world.phys.Vec3;
import org.junit.Test;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class ClientPlacedTravelTest extends MinecraftTestBase {
    private final PortalPose source = new PortalPose(new Vec3d(-211, 84, 74),
        Quaternion.axisAngleDegrees(new Vec3d(1, 3, -1).normalize(), 75), 3, 4);
    private final PortalPose destination = new PortalPose(new Vec3d(124, 9, -957),
        Quaternion.axisAngleDegrees(new Vec3d(3, -7, 2).normalize(), -134), 6, 8);
    private final PortalAffine sample = new PortalAffine(1, 2, source.affine(), source.toward(destination, 2), ShapeDescriptor.FULL);

    @Test
    public void approachAndCameraUseTheActualPlaneAndExit() {
        Vec3 eye = ClientTravelMotion.position(source.point(0.25, 0.65).add(source.normal().multiply(2)));
        assertEquals(2, ClientPlacedTravel.distance(sample, eye), 1e-8);
        assertEquals(3, ClientPlacedTravel.distance(sample, ClientTravelMotion.position(source.point(2, 0.5))), 1e-8);
        assertEquals(0, ClientTravelMotion.vector(ClientPlacedTravel.camera(sample, eye))
            .distance(destination.point(0.25, 0.65).add(destination.normal().multiply(4))), 1e-8);
        var camera = ClientPlacedTravel.facing(sample, SeamlessTravelFixtures.begin(true), GravityFrame.WORLD, 54, -21);
        assertEquals(0, Angles.direction(camera.yaw(), camera.pitch()).distance(
            sample.sourceToDestination().vector(Angles.direction(54, -21)).normalize()), 1e-6);
    }

    @Test
    public void anAffineArmCanWarmTheLevelWithoutEverPredictingAtItsTemplate() throws ReflectiveOperationException {
        try (var crossing = new ClientSeamlessTravelTest.Crossing(false)) {
            var session = crossing.client.session();
            when(session.hasMovingSurfaces()).thenReturn(true);
            when(session.affine(crossing.begin.sourceGeometry(), crossing.begin.sourceWorld())).thenReturn(sample);
            assertTrue(crossing.travel.arms().isEmpty());
            assertNull(crossing.travel.unprepared());
            assertSame(crossing.source, crossing.scope.minecraft.level);
            var before = ClientTravelMotion.capture(crossing.player);
            var accept = SeamlessTravelFixtures.accept(0.0625, 32);
            assertTrue(crossing.travel.receive(accept));
            assertSame(crossing.nether, crossing.scope.minecraft.level);
            verify(crossing.portalViews).crossed(null, crossing.source, crossing.nether, true);
            crossing.scope.worlds.verify(ClientWorldLoader::forceFullSectionDiscovery);
            assertFalse(crossing.travel.pending());
            assertEquals(1, crossing.scope.sent.stream().filter(TravelMessage.TravelCross.class::isInstance).count());
            Vec3d landing = new Vec3d(accept.pose().x(), accept.pose().y(), accept.pose().z());
            Vec3d delta = sample.sourceToDestination().vector(before.previousPosition().subtract(before.position()));
            assertEquals(0, landing.add(delta).distance(new Vec3d(crossing.player.xo, crossing.player.yo, crossing.player.zo)), 1e-9);
            verify(crossing.player).setDeltaMovement(ClientTravelMotion.position(accept.velocity()));
            verify(crossing.player).setYRot(accept.pose().yaw());
            verify(crossing.player).setXRot(accept.pose().pitch());
        }
    }

    @Test
    public void anAdjustedExitCarriesTheCapeAroundTheAcceptedFeet() {
        var from = SeamlessTravelFixtures.DESTINATION;
        var accepted = ClientPlacedTravel.accepted(sample, from, SeamlessTravelFixtures.accept(-0.5, -3));
        var carry = new ClientTravelMotion.Carry(1, 2, 3, 4, from.position().add(Vec3d.UNIT_X), from.position().add(Vec3d.UNIT_Y));
        var moved = carry.moved(from, accepted, sample.sourceToDestination());
        assertEquals(accepted.position().add(sample.sourceToDestination().vector(Vec3d.UNIT_X)), moved.cloak());
        assertEquals(accepted.position().add(sample.sourceToDestination().vector(Vec3d.UNIT_Y)), moved.previousCloak());
    }
}
