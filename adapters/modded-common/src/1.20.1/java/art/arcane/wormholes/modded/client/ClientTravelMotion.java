package art.arcane.wormholes.modded.client;

import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.optics.crossing.PlaneCrossing;
import art.arcane.optics.crossing.Pose;
import art.arcane.optics.crossing.GravityFrame;
import art.arcane.wormholes.modded.gravity.MinecraftGravityTransit;
import art.arcane.optics.crossing.PoseTransform;
import art.arcane.optics.frame.Frame;
import art.arcane.optics.frame.OpticTransform;
import art.arcane.optics.frame.Similarity;
import art.arcane.optics.math.Angles;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.transform.Affine;
import art.arcane.wormholes.network.client.TravelMessage;
import art.arcane.wormholes.transit.TransitOrientation;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;

final class ClientTravelMotion {
    private ClientTravelMotion() {
    }

    static Pose capture(LocalPlayer player) {
        return new Pose(vector(player.position()), new Vec3d(player.xo, player.yo, player.zo), new Vec3d(player.xOld, player.yOld, player.zOld),
            vector(player.getDeltaMovement()), player.getYRot(), player.getXRot(), player.yRotO, player.xRotO,
            player.yBodyRot, player.yBodyRotO, player.yHeadRot, player.yHeadRotO);
    }

    static void apply(LocalPlayer player, Pose pose) {
        player.setPos(position(pose.position()));
        player.xOld = pose.oldPosition().x();
        player.yOld = pose.oldPosition().y();
        player.zOld = pose.oldPosition().z();
        player.yRotO = pose.previousYaw();
        player.xRotO = pose.previousPitch();
        player.xo = pose.previousPosition().x();
        player.yo = pose.previousPosition().y();
        player.zo = pose.previousPosition().z();
        player.setDeltaMovement(position(pose.velocity()));
        player.setYRot(pose.yaw());
        player.setXRot(pose.pitch());
        player.yBodyRot = pose.bodyYaw();
        player.yBodyRotO = pose.previousBodyYaw();
        player.yHeadRot = pose.headYaw();
        player.yHeadRotO = pose.previousHeadYaw();
    }

    static Pose toward(TravelMessage.TravelBegin begin, Pose source) {
        return PoseTransform.apply(source, begin.sourceToDestination());
    }

    static Pose arrive(TravelMessage.TravelBegin begin, Pose source, Vec3d crossingPoint, GravityFrame gravity) {
        Similarity toward = begin.sourceToDestination();
        PlaneCrossing crossing = crossing(begin, source, crossingPoint);
        TravelMessage.ArrivalRules rules = begin.rules();
        return MinecraftGravityTransit.arrive(source, gravity, new MinecraftGravityTransit.Passage(crossing, toward,
            exitFrame(crossing.frame(), toward.rigid(), crossing.frontSide()), rules)).pose();
    }

    static float roll(TravelMessage.TravelBegin begin, Pose source, Vec3d crossingPoint) {
        if (begin.rules().rotateGravity()) {
            return 0.0F;
        }
        PlaneCrossing crossing = crossing(begin, source, crossingPoint);
        TravelMessage.ArrivalRules rules = begin.rules();
        return TransitOrientation.arrivalRoll(source, crossing, exitFrame(crossing.frame(), begin.sourceToDestination().rigid(), crossing.frontSide()),
            rules.orientation(), rules.gravityFlip());
    }

    static Frame exitFrame(Frame sourceView, OpticTransform toward, boolean front) {
        return new Frame(toward.face(sourceView.getNormal()), toward.face(sourceView.getRight()), toward.face(sourceView.getUp())).view(front);
    }

    static Pose reconcile(Pose current, Vec3d offset, Vec3d predictedVelocity, Vec3d authoritativeVelocity) {
        Pose moved = current.moved(offset);
        return moved.withVelocity(current.velocity().add(authoritativeVelocity.subtract(predictedVelocity)));
    }

    static Pose turned(Pose pose, float yaw, float pitch) {
        return new Pose(pose.position(), pose.previousPosition(), pose.oldPosition(), pose.velocity(), pose.yaw() + yaw,
            Math.clamp(pose.pitch() + pitch, -90.0F, 90.0F), pose.previousYaw() + yaw, Math.clamp(pose.previousPitch() + pitch, -90.0F, 90.0F),
            pose.bodyYaw() + yaw, pose.previousBodyYaw() + yaw, pose.headYaw() + yaw, pose.previousHeadYaw() + yaw);
    }

    static Vec3 point(Similarity toward, Vec3 point) {
        return position(toward.point(vector(point)));
    }

    static Angles.Look look(OpticTransform toward, float yaw, float pitch) {
        return toward.look(new Angles.Look(yaw, pitch));
    }

    static Carry carry(LocalPlayer player) {
        return new Carry(player.yBob, player.xBob, player.yBobO, player.xBobO, new Vec3d(player.xCloak, player.yCloak, player.zCloak),
            new Vec3d(player.xCloakO, player.yCloakO, player.zCloakO));
    }

    static Vec3d vector(Vec3 point) {
        return new Vec3d(point.x, point.y, point.z);
    }

    static Vec3 position(Vec3d point) {
        return new Vec3(point.x(), point.y(), point.z());
    }

    private static PlaneCrossing crossing(TravelMessage.TravelBegin begin, Pose source, Vec3d crossingPoint) {
        ApertureDescriptor geometry = begin.sourceGeometry();
        boolean front = geometry.frontSide();
        return new PlaneCrossing(geometry.frame().view(front), crossingPoint, crossingPoint, source.velocity(),
            Angles.direction(source.yaw(), source.pitch()), front);
    }

    record Carry(float yBob, float xBob, float yBobO, float xBobO, Vec3d cloak, Vec3d previousCloak) {
        Carry moved(Pose from, Pose to, Similarity toward) {
            return new Carry(yBob + to.yaw() - from.yaw(), xBob + to.pitch() - from.pitch(),
                yBobO + to.previousYaw() - from.previousYaw(), xBobO + to.previousPitch() - from.previousPitch(),
                toward.point(cloak), toward.point(previousCloak));
        }

        Carry moved(Pose from, Pose to, Affine toward) {
            return new Carry(yBob + to.yaw() - from.yaw(), xBob + to.pitch() - from.pitch(),
                yBobO + to.previousYaw() - from.previousYaw(), xBobO + to.previousPitch() - from.previousPitch(),
                to.position().add(toward.vector(cloak.subtract(from.position()))),
                to.position().add(toward.vector(previousCloak.subtract(from.position()))));
        }

        void restore(LocalPlayer player) {
            player.yBob = yBob;
            player.xBob = xBob;
            player.yBobO = yBobO;
            player.xBobO = xBobO;
            player.xCloak = cloak.x();
            player.yCloak = cloak.y();
            player.zCloak = cloak.z();
            player.xCloakO = previousCloak.x();
            player.yCloakO = previousCloak.y();
            player.zCloakO = previousCloak.z();
        }
    }
}
