package art.arcane.wormholes.modded.clientview;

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
        var runtime = WormholesModRuntime.forServer(player.level().getServer());
        if (runtime == null) {
            return;
        }
        var registry = runtime.clientViews().registry();
        var session = registry == null ? null : registry.session(player.getUUID());
        if (session != null && session.nativeRendererSelected() && (session.caps() & ClientViewExtensions.PORTAL_GRAB) != 0L) {
            session.send(PortalGrabExtension.INSTANCE.wrap(new Gesture(held ? Action.HELD : Action.IDLE, 0)));
        }
    }
}
