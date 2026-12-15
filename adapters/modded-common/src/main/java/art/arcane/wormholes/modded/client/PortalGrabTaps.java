package art.arcane.wormholes.modded.client;

import art.arcane.wormholes.network.client.PortalGrabExtension.Action;
import com.mojang.blaze3d.platform.InputConstants;

/** Track real edges so taps shorter than one game tick count. A wheel chord never counts as a tap. */
final class PortalGrabTaps {
    private static final long TAP = 250_000_000L;
    private static final long DOUBLE_TAP = 350_000_000L;
    private int pressed;
    private long down;
    private long released;
    private boolean waiting;
    private boolean locked;

    static boolean shiftKey(int key) {
        return key == InputConstants.KEY_LSHIFT || key == InputConstants.KEY_RSHIFT;
    }

    Action key(int key, int event, long now) {
        if (!shiftKey(key) || event == InputConstants.REPEAT) {
            return null;
        }
        int side = key == InputConstants.KEY_LSHIFT ? 1 : 2;
        if (event == InputConstants.PRESS) {
            if (pressed == 0) {
                down = now;
            }
            pressed |= side;
            return null;
        }
        if (event != InputConstants.RELEASE || (pressed & side) == 0) {
            return null;
        }
        pressed &= ~side;
        if (pressed != 0) {
            return null;
        }
        if (now - down > TAP) {
            waiting = false;
            return null;
        }
        if (waiting && now - released <= DOUBLE_TAP) {
            waiting = false;
            locked = !locked;
            return locked ? Action.LOCK_SNAP : Action.UNLOCK_SNAP;
        }
        released = now;
        waiting = true;
        return locked ? null : Action.SNAP;
    }

    boolean locked() {
        return locked;
    }

    void interrupt() {
        waiting = false;
        pressed = 0;
    }

    void reset() {
        interrupt();
        locked = false;
    }
}
