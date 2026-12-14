package art.arcane.wormholes.modded.client;

import art.arcane.wormholes.modded.client.menu.ClientScreens;
import art.arcane.wormholes.modded.MinecraftPortalTools;
import art.arcane.wormholes.network.client.ClientViewExtensions;
import art.arcane.wormholes.network.client.PortalGrabExtension;
import art.arcane.wormholes.network.client.PortalGrabExtension.Action;
import art.arcane.wormholes.network.client.PortalGrabExtension.Gesture;
import net.minecraft.client.Minecraft;

/** Only take over the wand while editing, leaving ordinary selection and hotbar scrolling intact. */
public final class PortalGrabInput {
    private boolean held;
    private boolean useDown;
    private boolean attackDown;
    private double remainder;
    private Action wheel;

    private static PortalGrabInput active() {
        var client = WormholesClient.instance();
        var game = Minecraft.getInstance();
        return client != null && client.session().active() && client.session().has(ClientViewExtensions.PORTAL_GRAB)
            && ClientScreens.current() == null && game.player != null && MinecraftPortalTools.isWand(game.player.getMainHandItem())
            ? client.session().grab : null;
    }

    void held(boolean value) {
        held = value;
        remainder = 0;
        wheel = null;
    }

    public static void tick() {
        var client = WormholesClient.instance();
        if (client != null) {
            var input = client.session().grab;
            var options = Minecraft.getInstance().options;
            input.useDown &= options.keyUse.isDown();
            input.attackDown &= options.keyAttack.isDown();
        }
    }

    public static boolean use() {
        var input = active();
        if (input == null || input.useDown) {
            return input != null;
        }
        if (!input.held && !Minecraft.getInstance().player.isShiftKeyDown()) {
            return false;
        }
        input.useDown = true;
        Action action = input.held ? Action.RELEASE : Action.GRAB;
        if (input.held && WormholesClient.instance().session().has(ClientViewExtensions.PORTAL_GRAB_SNAP)) {
            action = Minecraft.getInstance().player.isShiftKeyDown() ? Action.RELEASE_SNAPPED : Action.RELEASE_FREE;
        }
        send(action, 0);
        return true;
    }

    public static boolean attack(boolean start) {
        var input = active();
        if (input == null || !input.held && !input.attackDown) {
            return false;
        }
        if (start && !input.attackDown) {
            input.attackDown = true;
            send(Action.CANCEL, 0);
        }
        return true;
    }

    public static boolean scroll(double delta) {
        var input = active();
        if (input == null || !input.held || !Double.isFinite(delta)) {
            return false;
        }
        int steps = input.steps(PortalGrabKeys.action(), delta);
        if (steps != 0) {
            send(input.wheel, steps);
        }
        return true;
    }

    int steps(Action action, double delta) {
        if (action != wheel || delta * remainder < 0) {
            wheel = action;
            remainder = 0;
        }
        remainder += delta;
        int whole = (int) remainder;
        remainder -= whole;
        return Math.max(-8, Math.min(8, whole));
    }

    static Action adjustment(boolean alt, boolean shift, boolean control) {
        return alt ? control ? Action.ROLL : shift ? Action.PITCH : Action.YAW : shift ? Action.SIZE : Action.DISTANCE;
    }

    private static void send(Action action, int steps) {
        WormholesClient.instance().send(PortalGrabExtension.INSTANCE.wrap(new Gesture(action, steps)));
    }
}
