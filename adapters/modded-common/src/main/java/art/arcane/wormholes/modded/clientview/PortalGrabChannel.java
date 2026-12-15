package art.arcane.wormholes.modded.clientview;

import art.arcane.optics.portal.PortalPose;
import art.arcane.wormholes.modded.WormholesModRuntime;
import art.arcane.wormholes.network.client.ClientViewExtensions;
import art.arcane.wormholes.network.client.PortalGrabExtension;
import art.arcane.wormholes.network.client.PortalGrabExtension.Action;
import art.arcane.wormholes.network.client.PortalGrabExtension.Gesture;
import art.arcane.wormholes.render.client.session.ClientViewTravel;
import net.minecraft.server.level.ServerPlayer;

public final class PortalGrabChannel {
    private PortalGrabChannel() {}

    static void drain(WormholesModRuntime runtime, ServerPlayer player, ClientViewTravel<?> travel) {
        for (Gesture gesture; (gesture = travel.takeGesture()) != null;) {
            runtime.tools().manipulate(player, gesture);
        }
    }

    public static void held(ServerPlayer player, boolean held) {
        send(player, new Gesture(held ? Action.HELD : Action.IDLE, 0));
    }

    public static void outline(ServerPlayer player, PortalPose pose) {
        send(player, new Gesture(Action.OUTLINE, 0, pose));
    }

    private static void send(ServerPlayer player, Gesture gesture) {
        var runtime = WormholesModRuntime.forServer(player.level().getServer());
        if (runtime == null) {
            return;
        }
        var registry = runtime.clientViews().registry();
        var session = registry == null ? null : registry.session(player.getUUID());
        long required = gesture.action().explicitControls() ? ClientViewExtensions.PORTAL_GRAB_CONTROLS : ClientViewExtensions.PORTAL_GRAB;
        if (session != null && session.nativeRendererSelected() && (session.caps() & required) != 0L) {
            session.send(PortalGrabExtension.INSTANCE.wrap(gesture));
        }
    }
}
