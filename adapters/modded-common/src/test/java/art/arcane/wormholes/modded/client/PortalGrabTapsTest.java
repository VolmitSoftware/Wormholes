package art.arcane.wormholes.modded.client;

import art.arcane.wormholes.network.client.PortalGrabExtension.Action;
import org.junit.Test;

import static com.mojang.blaze3d.platform.InputConstants.*;
import static org.junit.Assert.*;

public class PortalGrabTapsTest {
    private final PortalGrabTaps input = new PortalGrabTaps();

    private Action tap(int key, long atMillis) {
        assertNull(input.key(key, PRESS, atMillis * 1_000_000));
        return input.key(key, RELEASE, (atMillis + 20) * 1_000_000);
    }

    @Test
    public void twoSubTickTapsLockAndTwoMoreUnlockWithoutAnExtraSnap() {
        assertEquals(Action.SNAP, tap(KEY_LSHIFT, 0));
        assertEquals(Action.LOCK_SNAP, tap(KEY_RSHIFT, 50));
        assertTrue(input.locked());
        assertNull(tap(KEY_LSHIFT, 500));
        assertEquals(Action.UNLOCK_SNAP, tap(KEY_LSHIFT, 790));
        assertFalse(input.locked());
        assertEquals(Action.SNAP, tap(KEY_RSHIFT, 840));
        assertEquals(Action.SNAP, tap(KEY_RSHIFT, 1200));
    }

    @Test
    public void repeatOverlappingShiftsAndLongHoldsCannotManufactureADoubleTap() {
        assertNull(input.key(KEY_LSHIFT, RELEASE, 0));
        assertNull(input.key(KEY_RSHIFT, PRESS, 10));
        assertNull(input.key(KEY_RSHIFT, REPEAT, 12));
        assertNull(input.key(KEY_LSHIFT, PRESS, 15));
        assertNull(input.key(KEY_LSHIFT, RELEASE, 30));
        assertEquals(Action.SNAP, input.key(KEY_RSHIFT, RELEASE, 40));
        assertNull(input.key(KEY_RSHIFT, PRESS, 100));
        assertNull(input.key(KEY_RSHIFT, REPEAT, 250_000_000));
        assertNull(input.key(KEY_RSHIFT, RELEASE, 300_000_000));
        assertEquals(Action.SNAP, tap(KEY_LSHIFT, 310));
        assertFalse(input.locked());
    }

    @Test
    public void wheelChordsAndMenusInterruptPairsAndReleaseResetsTheLock() {
        assertEquals(Action.SNAP, tap(KEY_LSHIFT, 0));
        assertNull(input.key(KEY_LSHIFT, PRESS, 40_000_000));
        input.interrupt();
        assertNull(input.key(KEY_LSHIFT, RELEASE, 60_000_000));
        assertEquals(Action.SNAP, tap(KEY_LSHIFT, 80));
        assertEquals(Action.LOCK_SNAP, tap(KEY_RSHIFT, 140));
        input.interrupt();
        assertTrue(input.locked());
        input.reset();
        assertFalse(input.locked());
        assertEquals(Action.SNAP, tap(KEY_LSHIFT, 200));
    }
}
