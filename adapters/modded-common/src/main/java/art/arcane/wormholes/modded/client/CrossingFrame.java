package art.arcane.wormholes.modded.client;

import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.optics.crossing.GravityFrame;
import art.arcane.optics.crossing.LookTransfer;
import art.arcane.optics.frame.AxisPermutation;
import art.arcane.optics.frame.Similarity;
import art.arcane.optics.gravity.MinecraftGravity;
import art.arcane.optics.gravity.client.GravityRenderTransform;
import art.arcane.optics.math.Angles;
import art.arcane.optics.math.Box;
import art.arcane.optics.math.Vec3d;
import art.arcane.wormholes.modded.client.render.dh.DhPortalRendering;
import art.arcane.wormholes.modded.client.render.stencil.PortalSurface;
import art.arcane.wormholes.modded.client.render.stencil.PortalView;
import art.arcane.wormholes.modded.client.render.stencil.PortalViews;
import art.arcane.wormholes.modded.client.world.LevelScenes;
import art.arcane.wormholes.modded.mixin.client.CameraPoseAccess;
import art.arcane.wormholes.network.client.TravelMessage;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

import java.util.Collection;

/** Shows the destination while the camera is already behind an opening the player has not passed yet. */
public final class CrossingFrame {
    private static final double POLE_EPSILON = 1.0E-9D;

    private final ResidentLevels residents;
    private final ViewBobDamping damping = new ViewBobDamping();
    private PortalViews.Crossing crossing;
    private View applied;

    CrossingFrame(ResidentLevels residents) {
        this.residents = residents;
    }

    public double bobFactor() {
        return damping.factor();
    }

    public PortalViews.Crossing crossing() {
        return crossing;
    }

    /** Whether the camera stands in the destination now. */
    public boolean active() {
        return applied != null;
    }

    void clear() {
        crossing = null;
        applied = null;
        damping.reset();
    }

    /** Moves the camera through the opening it is behind, if any. {@code returning} leads back where the player came from. */
    void update(Camera camera, float partialTick, double seconds, Collection<TravelMessage.TravelBegin> arms, PortalView returning) {
        crossing = null;
        applied = null;
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;
        LocalPlayer player = minecraft.player;
        if (level == null || player == null || !camera.isInitialized() || CrossingCamera.entity(camera) != player) {
            damping.reset();
            return;
        }
        Vec3 eye = player.getEyePosition(partialTick);
        Vec3d from = ClientTravelMotion.vector(eye);
        Vec3d to = ClientTravelMotion.vector(CrossingCamera.position(camera));
        String dimension = CrossingCamera.dimension(level);
        TravelMessage.TravelBegin through = null;
        double first = Double.POSITIVE_INFINITY;
        double nearest = returning != null && returning.source() == level ? returning.surface().distance(from) : Double.POSITIVE_INFINITY;
        for (TravelMessage.TravelBegin arm : arms) {
            if (!arm.sourceWorld().equals(dimension)) {
                continue;
            }
            nearest = Math.min(nearest, distance(arm.sourceGeometry(), eye));
            double fraction = arm.sourceGeometry().crossingFraction(from, to);
            if (fraction < first) {
                first = fraction;
                through = arm;
            }
        }
        damping.update(nearest, seconds);
        if (through != null) {
            ClientLevel destination = through.resident() ? residents.level(through.levelHandle()) : level;
            if (destination != null) {
                enter(camera, player, new PortalViews.Crossing(through.token(), destination, PortalSurface.of(through.sourceGeometry()),
                    through.sourceToDestination()), eye);
            }
        } else if (returning != null) {
            enterReturn(camera, player, returning, eye, from, to);
        }
    }

    /** Runs a part of the frame with the level the camera stands in as the game's. */
    public void within(Runnable action) {
        View current = applied;
        if (current == null || current.level() == Minecraft.getInstance().level) {
            action.run();
            return;
        }
        try (DhPortalRendering.Scope lods = DhPortalRendering.openMain(current.level())) {
            LevelScenes.standIn(current.level(), action);
        }
        LevelScenes.viewed(current.level(), current.camera());
    }

    /** Puts the camera back where the game had it. */
    public void finish(Camera camera) {
        View current = applied;
        if (current == null) {
            return;
        }
        applied = null;
        CameraPoseAccess access = (CameraPoseAccess) camera;
        access.wormholes$rotation(current.look().yaw(), current.look().pitch());
        ((CameraOrientationAccess) camera).wormholes$orientation(current.orientation());
        access.wormholes$position(current.position());
        CrossingCamera.moved(camera);
    }

    private void enterReturn(Camera camera, LocalPlayer player, PortalView returning, Vec3 eye, Vec3d from, Vec3d to) {
        double before = returning.surface().signedDistance(from);
        double after = returning.surface().signedDistance(to);
        if (before <= 0.0D || after > 0.0D || !returning.surface().contains(from.add(to.subtract(from).multiply(before / (before - after))))) {
            return;
        }
        enter(camera, player, new PortalViews.Crossing(returning.key(), returning.destination(), returning.surface(), returning.toDestination()), eye);
    }

    private void enter(Camera camera, LocalPlayer player, PortalViews.Crossing through, Vec3 eye) {
        Similarity toward = through.toward();
        Vec3 position = CrossingCamera.position(camera);
        Vec3 mapped = camera.isDetached() ? DetachedCamera.place(through, camera, player, eye, position) : ClientTravelMotion.point(toward, position);
        Angles.Look look = CrossingCamera.look(camera);
        Quaternionf orientation = CrossingCamera.orientation(camera);
        crossing = through;
        applied = new View(through.level(), mapped, position, look, orientation);
        CameraPoseAccess access = (CameraPoseAccess) camera;
        access.wormholes$position(mapped);
        if (toward.rigid().permutation().reflects()) {
            LookTransfer transfer = LookTransfer.of(look, toward);
            access.wormholes$rotation(transfer.yaw(), Math.clamp(transfer.pitch(), -90.0F, 90.0F));
            ClientCameraRoll.rotate(camera, -transfer.roll());
        } else {
            Angles.Look turned = mappedLook(toward.rigid().permutation(), MinecraftGravity.frame(player), look.yaw(), look.pitch());
            access.wormholes$rotation(turned.yaw(), turned.pitch());
            ((CameraOrientationAccess) camera).wormholes$orientation(GravityRenderTransform.through(toward.rigid().permutation(), orientation));
        }
        CrossingCamera.moved(camera);
    }

    private static Angles.Look mappedLook(AxisPermutation rotation, GravityFrame gravity, float yaw, float pitch) {
        if (rotation.equals(AxisPermutation.IDENTITY)) {
            return new Angles.Look(yaw, pitch);
        }
        AxisPermutation worldRotation = rotation.compose(gravity.orientation());
        double[] forward = new double[3];
        Angles.directionInto(yaw, pitch, forward);
        worldRotation.vectorInto(forward[0], forward[1], forward[2], forward);
        if (Math.hypot(forward[0], forward[2]) > POLE_EPSILON) {
            return Angles.look(forward[0], forward[1], forward[2]);
        }
        double[] up = new double[3];
        Angles.directionInto(yaw, pitch - 90.0F, up);
        worldRotation.vectorInto(up[0], up[1], up[2], up);
        double sign = forward[1] < 0.0D ? 1.0D : -1.0D;
        return new Angles.Look(Angles.yaw(sign * up[0], sign * up[2]), forward[1] < 0.0D ? 90.0F : -90.0F);
    }

    static double distance(ApertureDescriptor geometry, Vec3 point) {
        Box area = geometry.apertureArea();
        double plane = geometry.planeCoordinate();
        double x = Math.clamp(point.x, area.getXa(), area.getXb());
        double y = Math.clamp(point.y, area.getYa(), area.getYb());
        double z = Math.clamp(point.z, area.getZa(), area.getZb());
        switch (geometry.facingDirection().getAxis()) {
            case X -> x = plane;
            case Y -> y = plane;
            case Z -> z = plane;
        }
        return point.distanceTo(new Vec3(x, y, z));
    }

    /** The pose the camera had, and where it stands in {@code level} instead. */
    private record View(ClientLevel level, Vec3 camera, Vec3 position, Angles.Look look, Quaternionf orientation) {
    }
}
