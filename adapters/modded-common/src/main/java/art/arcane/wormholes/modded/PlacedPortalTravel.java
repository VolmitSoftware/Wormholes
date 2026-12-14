package art.arcane.wormholes.modded;

import art.arcane.optics.crossing.ArrivalMomentum;
import art.arcane.optics.crossing.GravityFrame;
import art.arcane.optics.crossing.PlaneCrossing;
import art.arcane.optics.crossing.Pose;
import art.arcane.optics.math.Angles;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.portal.PortalMotion;
import art.arcane.optics.portal.PortalPose;
import art.arcane.optics.transform.Affine;
import art.arcane.wormholes.network.client.TravelMessage;
import net.minecraft.world.phys.AABB;

/** Continuous placement can rotate between the six block axes. Capture both frames before awaiting destination chunks. */
record PlacedPortalTravel(PortalMotion entry, PortalMotion exit, Affine toward) {
    static PlacedPortalTravel capture(MinecraftPortal from, MinecraftPortal to, double scale, long fromTick, long toTick) {
        return new PlacedPortalTravel(new PortalMotion(from.previousPose(fromTick), from.pose()),
            new PortalMotion(to.previousPose(toTick), to.pose()), from.pose().toward(to.pose(), scale));
    }

    static AABB search(MinecraftPortal portal, long tick, double radius) {
        PortalPose end = portal.pose();
        PortalPose start = portal.previousPose(tick);
        if (start == end) {
            return PortalFootprint.bounds(end).inflate(radius);
        }
        // A rotating corner may pass outside both endpoint boxes.
        double reach = 0.5 * Math.max(Math.hypot(start.width(), start.height()), Math.hypot(end.width(), end.height()));
        return new AABB(start.center().x(), start.center().y(), start.center().z(),
            end.center().x(), end.center().y(), end.center().z()).inflate(radius + reach);
    }

    static PlaneCrossing crossing(MinecraftPortal source, long tick, Vec3d start, Vec3d end, Vec3d eyeOffset,
                                  Vec3d velocity, Vec3d look, boolean carriesPlayer) {
        Vec3d from = start.add(eyeOffset);
        Vec3d to = end.add(eyeOffset);
        PortalMotion motion = new PortalMotion(source.previousPose(tick), source.pose());
        PortalMotion.Crossing hit = motion.crossing(from, to, source::containsPose);
        if (hit == null) {
            return null;
        }
        // A wand sweep alone must not transport a bystander or a vehicle carrying one.
        if (carriesPlayer && motion.start() != motion.end()
            && !walkedThrough(motion.start(), from, to, hit.frontSide()) && !walkedThrough(motion.end(), from, to, hit.frontSide())) {
            return null;
        }
        return new PlaneCrossing(source.getFrame().view(hit.frontSide()), source.pose().center(), end, velocity, look, hit.frontSide());
    }

    private static boolean walkedThrough(PortalPose plane, Vec3d from, Vec3d to, boolean front) {
        double side = front ? 1 : -1;
        double a = side * plane.signedDistance(from);
        double b = side * plane.signedDistance(to);
        return a >= 0 && b <= 0 && a - b > 1.0E-8D;
    }

    Vec3d target(Vec3d feet, Vec3d eyeOffset, Vec3d arrivalOffset) {
        return toward.point(feet.add(eyeOffset)).subtract(arrivalOffset);
    }

    Pose arrive(Pose departure, PlaneCrossing crossing, Vec3d feet, GravityFrame before, GravityFrame after,
                TravelMessage.ArrivalRules rules) {
        Vec3d relative = departure.velocity().subtract(entry.velocity(departure.position(), 1));
        Vec3d velocity = toward.vector(relative).add(exit.velocity(feet, 1));
        velocity = ArrivalMomentum.apply(velocity, rules.momentum(), rules.momentum().maxSpeed());
        Vec3d direction = before.toWorld(Angles.direction(departure.yaw(), departure.pitch()));
        Vec3d normal = exit.end().normal();
        Vec3d look = switch (rules.orientation()) {
            case FRAME -> toward.vector(direction);
            case LOOK -> direction;
            case SNAP -> normal.multiply(crossing.frontSide() ? -1 : 1);
            case MIRROR -> Angles.reflect(toward.vector(direction), normal);
        };
        Angles.Look rotation = Angles.Look.of(after.toLocal(look.normalize()));
        float yaw = Angles.unwrap(rotation.yaw(), departure.yaw());
        float delta = yaw - departure.yaw();
        return new Pose(feet, feet, feet, velocity, yaw, rotation.pitch(), yaw, rotation.pitch(),
            departure.bodyYaw() + delta, departure.bodyYaw() + delta, departure.headYaw() + delta, departure.headYaw() + delta);
    }
}
