package art.arcane.wormholes.render.client.session;

import art.arcane.optics.crossing.GravityFrame;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.optics.frame.OpticTransform;
import art.arcane.optics.math.Face;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.plate.ViewPlate;
import art.arcane.optics.stream.BrickLightSource;
import art.arcane.optics.stream.SessionPalette;
import art.arcane.optics.stream.ViewStreamCapability;
import art.arcane.optics.stream.ViewStreamCodec;
import art.arcane.optics.stream.ViewStreamEndpoints;
import art.arcane.optics.stream.ViewStreamExtension;
import art.arcane.optics.stream.ViewStreamHandshake;
import art.arcane.optics.stream.ViewStreamHooksFactory;
import art.arcane.optics.stream.ViewStreamInbound;
import art.arcane.optics.stream.ViewStreamLimits;
import art.arcane.optics.stream.ViewStreamMessage;
import art.arcane.optics.stream.ViewStreamOptions;
import art.arcane.optics.stream.ViewStreamPhase;
import art.arcane.optics.stream.ViewStreamPlatform;
import art.arcane.optics.stream.ViewStreamProtocolException;
import art.arcane.optics.stream.ViewStreamSession;
import art.arcane.optics.stream.ViewStreamSessionRegistry;
import art.arcane.optics.stream.ViewStreamTransport;
import art.arcane.wormholes.config.toml.ClientViewConfig;
import art.arcane.wormholes.network.client.ClientViewExtensions;
import art.arcane.wormholes.network.client.FxExtension;
import art.arcane.wormholes.network.client.PortalGrabExtension;
import art.arcane.wormholes.network.client.PortalGrabExtension.Action;
import art.arcane.wormholes.network.client.PortalGrabExtension.Gesture;
import art.arcane.wormholes.network.client.RootSourceExtension;
import art.arcane.wormholes.network.client.TravelExtension;
import art.arcane.wormholes.network.client.TravelMessage;

final class ClientViewTravelTest {
    private static final int DATA_VERSION = 4325;
    private static final long REMOTE_VIEW = ViewStreamCapability.of(ViewStreamCapability.PLATES, ViewStreamCapability.MESH_RENDER)
        | ClientViewExtensions.REMOTE_VIEW;
    private static final long SEAMLESS = REMOTE_VIEW | ClientViewExtensions.SEAMLESS_TRAVEL | ClientViewExtensions.ROOT_SOURCE;
    private static final long GRAB = ViewStreamCapability.of(ViewStreamCapability.PLATES, ViewStreamCapability.MESH_RENDER,
        ViewStreamCapability.AFFINE_PORTALS) | ClientViewExtensions.PORTAL_GRAB;
    private static final List<ViewStreamExtension<?>> EXTENSIONS = List.of(FxExtension.INSTANCE, TravelExtension.INSTANCE,
        RootSourceExtension.INSTANCE, PortalGrabExtension.INSTANCE);
    private static final ViewStreamCodec CODEC = new ViewStreamCodec(EXTENSIONS);
    private static final UUID PLAYER = new UUID(3L, 4L);

    private final List<byte[]> frames = new ArrayList<byte[]>();

    @Test
    void travelHooksHangOffEverySession() {
        ViewStreamSession<String, String> session = open();
        ClientViewTravel<String> travel = ClientViewTravel.of(session);
        assertSame(travel, session.hooks());
        assertEquals("observer", travel.player());
        assertEquals(PLAYER, travel.playerId());
    }

    @Test
    void sessionsWithoutTravelHooksAreRejected() {
        ViewStreamSessionRegistry<String, String> registry = new ViewStreamSessionRegistry<String, String>(platform(null), options());
        ViewStreamSession<String, String> session = registry.open(PLAYER, "observer", 0L);
        assertThrows(IllegalStateException.class, () -> ClientViewTravel.of(session));
    }

    @Test
    void aVanillaSessionCarriesNoTravel() {
        ClientViewTravel<String> travel = ClientViewTravel.of(open());

        assertFalse(travel.remoteViewSelected());
        assertFalse(travel.sendTravel(cancel()));
        assertFalse(travel.sendTravel(new TravelMessage.RemoteLevelClose(4)));
        assertTrue(frames.isEmpty());
    }

    @Test
    void remoteViewWithoutSeamlessTravelStreamsRoutesButSendsNoArms() throws ViewStreamProtocolException {
        ViewStreamSession<String, String> session = open();
        ClientViewTravel<String> travel = ClientViewTravel.of(session);
        negotiate(session, REMOTE_VIEW);
        frames.clear();

        assertTrue(travel.remoteViewSelected());
        assertFalse(travel.seamlessSelected());
        assertTrue(travel.sendTravel(new TravelMessage.RemoteLevelClose(4)));
        assertFalse(travel.sendTravel(cancel()), "arms need seamless travel");
        assertEquals(1, frames.size());
    }

    @Test
    void seamlessSessionsSendArmsButNeverServerboundTravel() throws ViewStreamProtocolException {
        ViewStreamSession<String, String> session = open();
        ClientViewTravel<String> travel = ClientViewTravel.of(session);
        negotiate(session, SEAMLESS);
        frames.clear();

        assertTrue(travel.seamlessSelected());
        assertTrue(travel.sendTravel(cancel()));
        assertEquals(TravelExtension.INSTANCE.wrap(cancel()), CODEC.decodeS2C(frames.getLast(), ViewStreamCapability.ALL).message());
        assertFalse(travel.sendTravel(cross()), "serverbound travel is never sent");
        assertTrue(travel.sendTravel(new TravelMessage.EntityCrossed(0, 42, OpticTransform.IDENTITY, new Vec3d(0, 0, 0), Face.U,
            new Vec3d(0, 0, 0), GravityFrame.WORLD, GravityFrame.WORLD)));
        assertEquals(2, frames.size());
    }

    @Test
    void serverboundCrossesQueueOnlyForSeamlessSessions() throws ViewStreamProtocolException {
        byte[] payload = CODEC.encodeC2S(TravelExtension.INSTANCE.wrap(cross()));
        ViewStreamSession<String, String> routes = open();
        assertEquals(ViewStreamInbound.IGNORED, routes.receive(payload, 0, payload.length), "travel waits for negotiation");
        negotiate(routes, REMOTE_VIEW);
        assertEquals(ViewStreamInbound.IGNORED, routes.receive(payload, 0, payload.length), "crossings need seamless travel");
        assertNull(ClientViewTravel.of(routes).takeSeamlessCross());

        ViewStreamSession<String, String> seamless = open();
        negotiate(seamless, SEAMLESS);
        assertEquals(ViewStreamInbound.HANDLED, seamless.receive(payload, 0, payload.length));
        assertEquals(cross(), ClientViewTravel.of(seamless).takeSeamlessCross());
        assertFalse(ClientViewTravel.of(seamless).onExtension("observer", "not travel"));
    }

    @Test
    void inputRequiresNegotiatedGrabsAndAffineRenderingButNoTravelRoute() throws ViewStreamProtocolException {
        var gesture = new Gesture(Action.GRAB, 0);
        byte[] payload = CODEC.encodeC2S(PortalGrabExtension.INSTANCE.wrap(gesture));
        for (long missing : new long[]{ClientViewExtensions.PORTAL_GRAB, ViewStreamCapability.AFFINE_PORTALS.mask(),
            ViewStreamCapability.PLATES.mask(), ViewStreamCapability.MESH_RENDER.mask()}) {
            var old = open();
            negotiate(old, GRAB & ~missing);
            assertEquals(0L, old.caps() & ClientViewExtensions.PORTAL_GRAB);
            assertEquals(ViewStreamInbound.IGNORED, old.receive(payload, 0, payload.length));
            assertNull(ClientViewTravel.of(old).takeGesture());
        }
        var session = open();
        assertEquals(ViewStreamInbound.IGNORED, session.receive(payload, 0, payload.length));
        negotiate(session, GRAB);
        var travel = ClientViewTravel.of(session);
        assertFalse(travel.seamlessSelected());
        assertFalse(travel.onExtension("observer", new Gesture(Action.RELEASE_SNAPPED, 0)));
        assertEquals(ViewStreamInbound.HANDLED, session.receive(payload, 0, payload.length));
        assertFalse(travel.onExtension("observer", new Gesture(Action.HELD, 0)));
        assertFalse(travel.onExtension("observer", new Gesture(Action.IDLE, 0)));
        var adjust = new Gesture(Action.YAW, -3);
        var release = new Gesture(Action.RELEASE, 0);
        assertTrue(travel.onExtension("observer", adjust));
        assertTrue(travel.onExtension("observer", release));
        assertEquals(gesture, travel.takeGesture());
        assertEquals(adjust, travel.takeGesture());
        assertEquals(release, travel.takeGesture());
        assertNull(travel.takeGesture());
    }

    @Test
    void newGrabGesturesRequireAnExplicitNegotiation() throws ViewStreamProtocolException {
        var old = open();
        var modern = open();
        negotiate(old, GRAB | ClientViewExtensions.PORTAL_GRAB_SNAP);
        negotiate(modern, GRAB | ClientViewExtensions.PORTAL_GRAB_SNAP | ClientViewExtensions.PORTAL_GRAB_CONTROLS);
        for (var action : List.of(Action.GRAB_FREE, Action.SNAP, Action.LOCK_SNAP, Action.UNLOCK_SNAP)) {
            Gesture gesture = new Gesture(action, 0);
            byte[] bytes = CODEC.encodeC2S(PortalGrabExtension.INSTANCE.wrap(gesture));
            assertEquals(ViewStreamInbound.IGNORED, old.receive(bytes, 0, bytes.length));
            assertNull(ClientViewTravel.of(old).takeGesture());
            assertEquals(ViewStreamInbound.HANDLED, modern.receive(bytes, 0, bytes.length));
            assertEquals(gesture, ClientViewTravel.of(modern).takeGesture());
        }
    }

    @Test
    void wheelBurstsAreBoundedAndInputsCannotSurviveResetOrClose() throws ViewStreamProtocolException {
        var session = open();
        negotiate(session, GRAB);
        var travel = ClientViewTravel.of(session);
        for (int i = 0; i < 16; i++) {
            assertTrue(travel.onExtension("observer", new Gesture(Action.DISTANCE, 1)));
        }
        assertFalse(travel.onExtension("observer", new Gesture(Action.ROLL, -1)));
        travel.onReset("observer");
        assertNull(travel.takeGesture());
        assertTrue(travel.onExtension("observer", new Gesture(Action.GRAB, 0)));
        travel.onClose("observer");
        assertNull(travel.takeGesture());
    }

    @Test
    void aFullWheelQueuePreservesTheGrabAndPrioritizesReleaseOrCancel() throws ViewStreamProtocolException {
        var session = open();
        negotiate(session, GRAB | ClientViewExtensions.PORTAL_GRAB_SNAP);
        var travel = ClientViewTravel.of(session);
        for (var action : List.of(Action.RELEASE, Action.RELEASE_SNAPPED, Action.RELEASE_FREE, Action.CANCEL)) {
            var first = new Gesture(Action.GRAB, 0);
            var adjust = new Gesture(Action.SIZE, 1);
            var terminal = new Gesture(action, 0);
            assertTrue(travel.onExtension("observer", first));
            for (int i = 0; i < 14; i++) {
                assertTrue(travel.onExtension("observer", adjust));
            }
            assertTrue(travel.onExtension("observer", new Gesture(Action.YAW, 1)));
            assertTrue(travel.onExtension("observer", terminal));
            assertEquals(first, travel.takeGesture());
            for (int i = 0; i < 14; i++) {
                assertEquals(adjust, travel.takeGesture());
            }
            assertEquals(terminal, travel.takeGesture());
            assertNull(travel.takeGesture());
        }
    }

    @Test
    void portalUseRequiresBothPeersAndCannotSurviveReset() throws ViewStreamProtocolException {
        TravelMessage.PortalUse request = new TravelMessage.PortalUse(PLAYER, 3L, false, -137L);
        byte[] payload = CODEC.encodeC2S(TravelExtension.INSTANCE.wrap(request));
        ViewStreamSession<String, String> old = open();
        negotiate(old, SEAMLESS);
        assertEquals(ViewStreamInbound.IGNORED, old.receive(payload, 0, payload.length));
        assertNull(ClientViewTravel.of(old).takeUse());

        ViewStreamSession<String, String> session = open();
        negotiate(session, SEAMLESS | ClientViewExtensions.PORTAL_USE);
        ClientViewTravel<String> travel = ClientViewTravel.of(session);
        assertEquals(ViewStreamInbound.HANDLED, session.receive(payload, 0, payload.length));
        assertEquals(request, travel.takeUse());
        assertNull(travel.takeUse());
        assertTrue(travel.onExtension("observer", new TravelMessage.PortalUse(PLAYER, 4L, true, 7L)));
        travel.onReset("observer");
        assertNull(travel.takeUse());
        assertFalse(travel.sendTravel(request));
    }

    @Test
    void actionsNeedNegotiationKeepOrderAndStopAtReset() throws ViewStreamProtocolException {
        var target = new TravelMessage.PortalUse(PLAYER, 2L, false, 14L);
        var first = new TravelMessage.PortalAction(target, 1, 0, TravelMessage.Input.START);
        var last = new TravelMessage.PortalAction(target, 1, 1, TravelMessage.Input.CANCEL);
        var old = open();
        negotiate(old, SEAMLESS | ClientViewExtensions.PORTAL_USE);
        assertFalse(ClientViewTravel.of(old).onExtension("observer", first));
        var session = open();
        negotiate(session, SEAMLESS | ClientViewExtensions.PORTAL_USE | ClientViewExtensions.PORTAL_ACTION);
        var travel = ClientViewTravel.of(session);
        assertTrue(travel.onExtension("observer", first));
        assertTrue(travel.onExtension("observer", last));
        assertEquals(first, travel.takeAction());
        assertEquals(last, travel.takeAction());
        assertTrue(travel.onExtension("observer", first));
        travel.onReset("observer");
        assertNull(travel.takeAction());
    }

    @Test
    void onlyPeersNegotiatingEffectsReceiveBreakEvents() throws ViewStreamProtocolException {
        long actions = SEAMLESS | ClientViewExtensions.PORTAL_USE | ClientViewExtensions.PORTAL_ACTION;
        var broken = new TravelMessage.BlockBroken(new TravelMessage.PortalUse(PLAYER, 2L, false, 14L), 7);
        var old = open();
        negotiate(old, actions);
        assertFalse(ClientViewTravel.of(old).sendTravel(broken));
        var current = open();
        negotiate(current, actions | ClientViewExtensions.PORTAL_EFFECTS);
        assertTrue(ClientViewTravel.of(current).sendTravel(broken));
        assertEquals(TravelExtension.INSTANCE.wrap(broken), CODEC.decodeS2C(frames.getLast(), ViewStreamCapability.ALL).message());
    }

    @Test
    void pickItemRequiresNegotiationAndExpiresOnReset() throws ViewStreamProtocolException {
        var pick = new TravelMessage.PortalPickItem(new TravelMessage.PortalUse(PLAYER, 2L, false, 14L), false);
        long caps = SEAMLESS | ClientViewExtensions.PORTAL_USE;
        var old = open();
        negotiate(old, caps);
        assertFalse(ClientViewTravel.of(old).onExtension("observer", pick));
        var current = open();
        negotiate(current, caps | ClientViewExtensions.PORTAL_PICK);
        var travel = ClientViewTravel.of(current);
        assertTrue(travel.onExtension("observer", pick));
        assertFalse(travel.onExtension("observer", pick));
        assertEquals(pick, travel.takePick());
        assertTrue(travel.onExtension("observer", pick));
        travel.onReset("observer");
        assertNull(travel.takePick());
    }

    @Test
    void closingTheSessionDropsQueuedTravel() throws ViewStreamProtocolException {
        ViewStreamSession<String, String> session = open();
        ClientViewTravel<String> travel = ClientViewTravel.of(session);
        negotiate(session, SEAMLESS);
        assertTrue(travel.onExtension("observer", cross()));
        assertTrue(travel.onExtension("observer", new TravelMessage.RemoteViewAck(4, 0, 8)));

        travel.onClose("observer");

        assertNull(travel.takeSeamlessCross());
        List<TravelMessage.RemoteViewAck> acks = new ArrayList<TravelMessage.RemoteViewAck>();
        travel.drainAcks(acks::add);
        assertTrue(acks.isEmpty());
    }

    private static TravelMessage.TravelCancel cancel() {
        return new TravelMessage.TravelCancel(new UUID(1L, 2L), 3L);
    }

    private static TravelMessage.TravelCross cross() {
        return new TravelMessage.TravelCross(new UUID(1L, 2L), 3L, 1L, new TravelMessage.TravelPose(0.5D, 64.0D, 0.5D, 0.0F, 0.0F),
            new Vec3d(0.5D, 65.62D, 0.4D), new Vec3d(0.5D, 65.62D, 0.6D));
    }

    private ViewStreamSession<String, String> open() {
        ViewStreamSessionRegistry<String, String> registry = new ViewStreamSessionRegistry<String, String>(platform(ClientViewTravel::new), options());
        return registry.open(PLAYER, "observer", 0L);
    }

    private void negotiate(ViewStreamSession<String, String> session, long clientCaps) throws ViewStreamProtocolException {
        session.brand("fabric");
        session.offer(ViewStreamPhase.CONFIGURATION);
        ViewStreamMessage.Offer offer = (ViewStreamMessage.Offer) CODEC.decodeS2C(frames.getLast(),
            ViewStreamCapability.NONE).message();
        byte[] hello = CODEC.encodeC2S(ViewStreamHandshake.clientHello(offer, DATA_VERSION, clientCaps,
            ViewStreamLimits.DEFAULT_MAX_FRAME_BYTES, 0L, "fabric"));
        assertEquals(ViewStreamInbound.HELLO_ACCEPTED, session.receive(hello, 0, hello.length));
    }

    private ViewStreamPlatform<String, String> platform(ViewStreamHooksFactory<String, String> hooks) {
        return new ViewStreamPlatform<String, String>(new ViewStreamTransport<String>() {
            @Override
            public void send(String player, byte[] payload) {
                frames.add(payload);
            }

            @Override
            public void flush(String player) {
            }
        }, new NoEndpoints(), null, null, null, Runnable::run, state -> state, DATA_VERSION, ViewStreamCapability.ALL, null, null,
            EXTENSIONS, hooks);
    }

    private static ViewStreamOptions options() {
        return new ClientViewConfig().options(ViewStreamOptions.DEFAULT_INTEREST_GRACE_TICKS);
    }

    private static final class NoEndpoints implements ViewStreamEndpoints<String, String> {
        @Override
        public void interested(String observer, List<UUID> out) {
        }

        @Override
        public long geometryRevision(String observer, UUID portal) {
            return 0L;
        }

        @Override
        public ApertureDescriptor geometry(String observer, UUID portal, SessionPalette palette) {
            return null;
        }

        @Override
        public ViewPlate<String> plate(String observer, UUID portal, boolean firstAttendance) {
            return null;
        }

        @Override
        public boolean plateless(String observer, UUID portal) {
            return false;
        }

        @Override
        public ViewPlate<String> standbyPlate(String observer, UUID portal) {
            return null;
        }

        @Override
        public BrickLightSource lightBaseline(String observer, UUID portal, ViewPlate<String> plate) {
            return null;
        }

        @Override
        public void releaseVanilla(String observer, UUID portal) {
        }

        @Override
        public void nested(String observer, UUID parent, ApertureDescriptor parentGeometry, List<UUID> out) {
        }

        @Override
        public long nestedGeometryRevision(String observer, UUID parent, UUID child) {
            return 0L;
        }

        @Override
        public ApertureDescriptor nestedGeometry(String observer, UUID parent, UUID child, SessionPalette palette) {
            return null;
        }

        @Override
        public ViewPlate<String> nestedPlate(String observer, UUID parent, UUID child) {
            return null;
        }

        @Override
        public void effects(String observer, List<UUID> out) {
        }

        @Override
        public long effectGeometryRevision(String observer, UUID portal) {
            return 0L;
        }

        @Override
        public ApertureDescriptor effectGeometry(String observer, UUID portal, SessionPalette palette) {
            return null;
        }
    }
}
