package art.arcane.wormholes.network.client;

import art.arcane.optics.math.Vec3d;
import art.arcane.optics.portal.PortalPose;
import art.arcane.optics.transform.Quaternion;
import art.arcane.optics.stream.ViewStreamCapability;
import art.arcane.optics.stream.ViewStreamExtension;
import art.arcane.optics.stream.ViewStreamProtocolException;
import art.arcane.optics.stream.ViewStreamReader;
import art.arcane.optics.stream.ViewStreamWriter;

/** The client sends gestures only. The server chooses the portal and computes its pose. */
public enum PortalGrabExtension implements ViewStreamExtension<PortalGrabExtension.Gesture> {
    INSTANCE;

    private static final int INPUT = 71;
    private static final int STATE = 72;

    // Keep existing wire ordinals for clients that predate explicit snap state.
    public enum Action {
        GRAB, RELEASE, CANCEL, DISTANCE, SIZE, YAW, PITCH, ROLL, HELD, IDLE, RELEASE_FREE, RELEASE_SNAPPED,
        GRAB_FREE, SNAP, LOCK_SNAP, UNLOCK_SNAP, OUTLINE;

        public boolean explicitControls() {
            return this == GRAB_FREE || this == SNAP || this == LOCK_SNAP || this == UNLOCK_SNAP || this == OUTLINE;
        }

        public boolean grab() {
            return this == GRAB || this == GRAB_FREE;
        }

        public boolean release() {
            return this == RELEASE || this == RELEASE_FREE || this == RELEASE_SNAPPED;
        }
    }

    public record Gesture(Action action, int steps, PortalPose pose) {
        public Gesture(Action action, int steps) {
            this(action, steps, null);
        }

        public Gesture {
            if ((action == Action.OUTLINE) != (pose != null)) {
                throw new IllegalArgumentException("Only the server outline carries a pose");
            }
            boolean wheel = switch (action) {
                case DISTANCE, SIZE, YAW, PITCH, ROLL -> true;
                default -> false;
            };
            if (wheel != (steps != 0) || steps < -8 || steps > 8) {
                throw new IllegalArgumentException("Invalid portal adjustment");
            }
        }

        public boolean reply() {
            return action == Action.HELD || action == Action.IDLE || action == Action.OUTLINE;
        }
    }

    @Override public int firstId() { return INPUT; }
    @Override public int lastId() { return STATE; }
    @Override public boolean clientbound(int id) { return id == STATE; }
    @Override public boolean serverbound(int id) { return id == INPUT; }
    @Override public Class<Gesture> type() { return Gesture.class; }
    @Override public String name(int id) { return id == INPUT ? "PORTAL_GRAB" : "PORTAL_GRAB_STATE"; }
    @Override public int id(Gesture gesture) { return gesture.reply() ? STATE : INPUT; }
    @Override
    public long capabilities() {
        return ClientViewExtensions.PORTAL_GRAB | ClientViewExtensions.PORTAL_GRAB_SNAP | ClientViewExtensions.PORTAL_GRAB_CONTROLS;
    }

    @Override
    public long requires(long capability) {
        if (capability == ClientViewExtensions.PORTAL_GRAB_CONTROLS) {
            return ClientViewExtensions.PORTAL_GRAB_SNAP;
        }
        return capability == ClientViewExtensions.PORTAL_GRAB_SNAP
            ? ClientViewExtensions.PORTAL_GRAB : ViewStreamCapability.AFFINE_PORTALS.mask();
    }

    @Override
    public void encode(Gesture gesture, ViewStreamWriter out) {
        out.u8(gesture.action().ordinal());
        out.u8(gesture.steps() + 8);
        PortalPose pose = gesture.pose();
        if (pose != null) {
            out.f64(pose.center().x());
            out.f64(pose.center().y());
            out.f64(pose.center().z());
            out.f64(pose.rotation().x());
            out.f64(pose.rotation().y());
            out.f64(pose.rotation().z());
            out.f64(pose.rotation().w());
            out.f64(pose.width());
            out.f64(pose.height());
        }
    }

    @Override
    public Gesture decode(int id, ViewStreamReader in) throws ViewStreamProtocolException {
        int action = in.u8();
        if (action >= Action.values().length) {
            throw new ViewStreamProtocolException("Unknown portal gesture");
        }
        try {
            Action kind = Action.values()[action];
            int steps = in.u8() - 8;
            PortalPose pose = null;
            if (kind == Action.OUTLINE && id == STATE) {
                pose = new PortalPose(new Vec3d(in.f64(), in.f64(), in.f64()),
                    new Quaternion(in.f64(), in.f64(), in.f64(), in.f64()), in.f64(), in.f64());
            }
            Gesture gesture = new Gesture(kind, steps, pose);
            if (id != id(gesture)) {
                throw new ViewStreamProtocolException("Wrong portal gesture direction");
            }
            return gesture;
        } catch (IllegalArgumentException invalid) {
            throw new ViewStreamProtocolException("Invalid portal gesture", invalid);
        }
    }
}
