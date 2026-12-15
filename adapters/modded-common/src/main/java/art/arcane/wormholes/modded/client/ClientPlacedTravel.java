package art.arcane.wormholes.modded.client;

import art.arcane.optics.crossing.ArrivalOrientation;
import art.arcane.optics.crossing.GravityFrame;
import art.arcane.optics.crossing.LookTransfer;
import art.arcane.optics.crossing.Pose;
import art.arcane.optics.crossing.PoseTransform;
import art.arcane.optics.math.Angles;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.stream.ViewStreamMessage.PortalAffine;
import art.arcane.wormholes.network.client.TravelMessage;
import net.minecraft.world.phys.Vec3;

/** The affine sample guides rendering. Only the server's TravelAccept can place the player. */
final class ClientPlacedTravel {
    private ClientPlacedTravel() {}

    static PortalAffine sample(TravelMessage.TravelBegin arm) {
        var client = WormholesClient.instance();
        return arm == null || client == null ? null : client.session().affine(arm.sourceGeometry(), arm.sourceWorld());
    }

    static double distance(PortalAffine sample, Vec3 eye) {
        var aperture = sample.apertureToSource();
        Vec3d point = ClientTravelMotion.vector(eye);
        Vec3d local = aperture.inverse().point(point);
        return point.distance(aperture.point(new Vec3d(Math.clamp(local.x(), -1, 1), Math.clamp(local.y(), -1, 1), 0)));
    }

    static Vec3 camera(PortalAffine sample, Vec3 position) {
        return ClientTravelMotion.position(sample.sourceToDestination().point(ClientTravelMotion.vector(position)));
    }

    static LookTransfer facing(PortalAffine sample, TravelMessage.TravelBegin arm, GravityFrame gravity, float yaw, float pitch) {
        var toward = sample.sourceToDestination();
        Vec3d normal = toward.vector(sample.apertureToSource().vector(Vec3d.UNIT_Z));
        GravityFrame arrival = arm.rules().rotateGravity()
            ? gravity.transformed(arm.sourceToDestination().rigid().permutation()) : gravity;
        return ArrivalOrientation.transfer(toward, normal, arm.sourceGeometry().frontSide(), arm.rules().orientation(),
            gravity, arrival, new Angles.Look(yaw, pitch));
    }

    static Pose accepted(PortalAffine sample, Pose before, TravelMessage.TravelAccept accept) {
        var pose = accept.pose();
        return PoseTransform.rebase(before, sample.sourceToDestination(), new Vec3d(pose.x(), pose.y(), pose.z()),
            accept.velocity(), new Angles.Look(pose.yaw(), pose.pitch()));
    }
}
