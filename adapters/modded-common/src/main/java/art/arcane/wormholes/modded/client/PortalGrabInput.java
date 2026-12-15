package art.arcane.wormholes.modded.client;

import art.arcane.optics.portal.PortalPose;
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
    private final PortalGrabTaps taps = new PortalGrabTaps();
    private PortalPose previous;
    private PortalPose target;
    private long received;

    private static PortalGrabInput active() {
        var client = WormholesClient.instance();
        var game = Minecraft.getInstance();
        return client != null && client.session() != null && client.session().active() && client.session().has(ClientViewExtensions.PORTAL_GRAB)
            && ClientScreens.current() == null && game.player != null && MinecraftPortalTools.isWand(game.player.getMainHandItem())
            ? client.session().grab : null;
    }

    void held(boolean value) {
        if (held == value) {
            return;
        }
        held = value;
        taps.reset();
        previous = null;
        target = null;
        remainder = 0;
        wheel = null;
    }

    void outline(PortalPose pose, long now) {
        if (held) {
            previous = preview(now);
            target = pose;
            received = now;
        }
    }

    PortalPose preview(long now) {
        if (previous == null || now - received >= 50_000_000L) {
            return target;
        }
        return previous.interpolate(target, Math.max(0L, now - received) / 50_000_000.0D);
    }

    public static boolean showOutline() {
        var client = WormholesClient.instance();
        return client != null && client.session() != null && client.session().grab.target != null && active() != null;
    }

    public static void drawOutline(PortalGrabOutline.Lines lines) {
        var input = active();
        if (input != null && input.held && input.target != null) {
            PortalGrabOutline.draw(input.preview(WormholesClient.instance().session().frameTime()), input.taps.locked(), lines);
        }
    }

    public static void shift(int key, int event) {
        if (!PortalGrabTaps.shiftKey(key)) {
            return;
        }
        var input = active();
        if (input == null || !input.held || !controls()) {
            return;
        }
        Action action = input.taps.key(key, event, System.nanoTime());
        if (action != null) {
            send(action, 0);
        }
    }

    private static boolean controls() {
        var session = WormholesClient.instance().session();
        return session.has(ClientViewExtensions.PORTAL_GRAB_CONTROLS) && session.has(ClientViewExtensions.PORTAL_GRAB_SNAP);
    }

    public static void tick() {
        var client = WormholesClient.instance();
        if (client != null) {
            var input = client.session().grab;
            var options = Minecraft.getInstance().options;
            input.useDown &= options.keyUse.isDown();
            input.attackDown &= options.keyAttack.isDown();
            if (input.held && active() != input) {
                input.taps.interrupt();
            }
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
        if (controls()) {
            input.taps.interrupt();
            action = input.held ? Action.RELEASE_FREE : Action.GRAB_FREE;
        } else if (input.held && WormholesClient.instance().session().has(ClientViewExtensions.PORTAL_GRAB_SNAP)) {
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

    public static boolean scroll(double horizontal, double vertical) {
        var input = active();
        if (input == null || !input.held || !Double.isFinite(vertical) || !Double.isFinite(horizontal)) {
            return false;
        }
        Action action = PortalGrabKeys.action(controls());
        // Some platforms turn Shift + wheel into a horizontal scroll event.
        double delta = vertical == 0 && (action == Action.ROLL || action == Action.PITCH) ? horizontal : vertical;
        if (delta != 0) {
            input.taps.interrupt();
        }
        int steps = input.steps(action, delta);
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

    static Action adjustment(boolean alt, boolean shift, boolean control, boolean controls) {
        if (alt) {
            if (control && (!shift || !controls)) {
                return Action.ROLL;
            }
            return shift ? Action.PITCH : Action.YAW;
        }
        if (shift) {
            return controls ? Action.ROLL : Action.SIZE;
        }
        return controls && control ? Action.SIZE : Action.DISTANCE;
    }

    private static void send(Action action, int steps) {
        WormholesClient.instance().send(PortalGrabExtension.INSTANCE.wrap(new Gesture(action, steps)));
    }
}
