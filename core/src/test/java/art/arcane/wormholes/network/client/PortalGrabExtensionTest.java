package art.arcane.wormholes.network.client;

import java.util.List;

import art.arcane.optics.math.Vec3d;
import art.arcane.optics.portal.PortalPose;
import art.arcane.optics.stream.ViewStreamCapability;
import art.arcane.optics.transform.Quaternion;
import art.arcane.optics.stream.ViewStreamCodec;
import art.arcane.optics.stream.ViewStreamProtocolException;
import art.arcane.wormholes.network.client.PortalGrabExtension.Action;
import art.arcane.wormholes.network.client.PortalGrabExtension.Gesture;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PortalGrabExtensionTest {
    private static final PortalGrabExtension GRAB = PortalGrabExtension.INSTANCE;
    private static final ViewStreamCodec CODEC = new ViewStreamCodec(List.of(FxExtension.INSTANCE, TravelExtension.INSTANCE,
        RootSourceExtension.INSTANCE, LocalDestinationExtension.INSTANCE, ArrivalExtension.INSTANCE, GRAB));

    @Test
    void onlyModdedPeersWithTheCompleteAffinePipelineCanNegotiateGrabs() {
        long grab = ClientViewExtensions.PORTAL_GRAB;
        long affine = ViewStreamCapability.of(ViewStreamCapability.PLATES, ViewStreamCapability.MESH_RENDER,
            ViewStreamCapability.AFFINE_PORTALS);
        assertEquals(0L, ClientViewExtensions.CODEC.capabilities() & grab);
        assertEquals(grab, CODEC.capabilities() & grab);
        assertEquals(affine | grab, CODEC.settle(affine | grab));
        long snap = ClientViewExtensions.PORTAL_GRAB_SNAP;
        assertEquals(affine, CODEC.settle(affine | snap));
        assertEquals(affine | grab | snap, CODEC.settle(affine | grab | snap));
        long controls = ClientViewExtensions.PORTAL_GRAB_CONTROLS;
        assertEquals(affine | grab, CODEC.settle(affine | grab | controls));
        assertEquals(affine | grab | snap | controls, CODEC.settle(affine | grab | snap | controls));
        for (var prerequisite : ViewStreamCapability.decode(affine)) {
            assertEquals(0L, CODEC.settle((affine | grab) & ~prerequisite.mask()) & grab, prerequisite.name());
        }
    }

    @Test
    void gestureWireFormatKeepsInputAndStateInOppositeDirections() throws ViewStreamProtocolException {
        for (var action : Action.values()) {
            switch (action) {
                case GRAB, GRAB_FREE, RELEASE, RELEASE_SNAPPED, RELEASE_FREE, CANCEL, SNAP, LOCK_SNAP, UNLOCK_SNAP -> input(new Gesture(action, 0));
                case DISTANCE, SIZE, YAW, PITCH, ROLL -> {
                    for (int steps : new int[]{-8, -1, 1, 8}) {
                        input(new Gesture(action, steps));
                    }
                }
                case OUTLINE -> {
                    var pose = new PortalPose(new Vec3d(-1.2, 273, 0.125), Quaternion.axisAngleDegrees(Vec3d.UNIT_Y, 72), 1.5, 5);
                    var message = GRAB.wrap(new Gesture(action, 0, pose));
                    byte[] encoded = CODEC.encodeS2C(message, 1, 0);
                    assertEquals(message, CODEC.decodeS2C(encoded, ViewStreamCapability.ALL).message());
                    assertThrows(ViewStreamProtocolException.class, () -> CODEC.encodeC2S(message));
                    assertThrows(IllegalArgumentException.class, () -> new Gesture(Action.GRAB, 0, pose));
                    assertThrows(IllegalArgumentException.class, () -> new Gesture(Action.OUTLINE, 0));
                    assertThrows(ViewStreamProtocolException.class, () -> CODEC.decodeC2S(new byte[]{71, (byte) action.ordinal(), 8}));
                }
                case HELD, IDLE -> {
                    var message = GRAB.wrap(new Gesture(action, 0));
                    assertEquals(72, message.id());
                    assertEquals(message, CODEC.decodeS2C(CODEC.encodeS2C(message, 1, 0), ViewStreamCapability.ALL).message());
                    assertThrows(ViewStreamProtocolException.class, () -> CODEC.encodeC2S(message));
                }
            }
        }
    }

    private static void input(Gesture gesture) throws ViewStreamProtocolException {
        var message = GRAB.wrap(gesture);
        assertEquals(71, message.id());
        assertEquals(message, CODEC.decodeC2S(CODEC.encodeC2S(message)));
        assertThrows(ViewStreamProtocolException.class, () -> CODEC.encodeS2C(message, 1, 0));
    }

    @Test
    void invalidStepsUnknownActionsAndWrongDirectionAreRejectedOnDecode() throws ViewStreamProtocolException {
        assertThrows(IllegalArgumentException.class, () -> new Gesture(Action.GRAB, 1));
        assertThrows(IllegalArgumentException.class, () -> new Gesture(Action.PITCH, 0));
        assertThrows(IllegalArgumentException.class, () -> new Gesture(Action.SIZE, -9));
        assertThrows(IllegalArgumentException.class, () -> new Gesture(Action.ROLL, 9));
        byte grab = (byte) Action.GRAB.ordinal();
        for (byte[] bytes : List.of(new byte[]{71, -1, 8}, new byte[]{71, grab}, new byte[]{71, grab, 8, 0},
            new byte[]{71, grab, 9}, new byte[]{71, (byte) Action.SIZE.ordinal(), 8},
            new byte[]{71, (byte) Action.YAW.ordinal(), 17}, new byte[]{71, (byte) Action.PITCH.ordinal(), -1},
            new byte[]{71, (byte) Action.HELD.ordinal(), 8}, new byte[]{72, (byte) Action.IDLE.ordinal(), 8})) {
            assertThrows(ViewStreamProtocolException.class, () -> CODEC.decodeC2S(bytes));
        }
        byte[] state = CODEC.encodeS2C(GRAB.wrap(new Gesture(Action.HELD, 0)), 7, 0);
        state[state.length - 2] = grab;
        assertThrows(ViewStreamProtocolException.class, () -> CODEC.decodeS2C(state, ViewStreamCapability.ALL));
    }
}
