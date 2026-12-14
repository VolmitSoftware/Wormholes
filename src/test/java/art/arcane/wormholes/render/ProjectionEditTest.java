package art.arcane.wormholes.render;

import art.arcane.optics.view.WorldChangeTracker;
import org.bukkit.Location;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

final class ProjectionEditTest {
    private final Location origin = new Location(null, -0.5, 62.5, 16);
    private final UUID world = UUID.randomUUID();

    @Test
    void namespacedFillReversedAcrossNegativeBoundariesMarksEachColumnOnce() {
        var tracker = new WorldChangeTracker();
        var edit = ProjectionEdit.parse("/minecraft:fill  ~1 ~ ~ ~-16 ~-1 ~-1 minecraft:stone replace dirt", origin);
        edit.invalidate(tracker, world);
        assertEquals(6, tracker.currentVersion());
        for (int x = -2; x <= 0; x++) {
            for (int z = 0; z <= 1; z++) assertTrue(tracker.dirtySince(world, x, z, x, z, 0));
        }
        assertFalse(tracker.dirtySince(world, 1, 0, 1, 1, 0));
    }

    @Test
    void setBlockIgnoresPayloadAndPreservesRelativeOffsets() {
        assertEquals(new ProjectionEdit(-2, 62, 7, -2, 62, 7),
            ProjectionEdit.parse("setblock ~-1 ~ 7 oak_sign{front_text:{messages:['a b']}}", origin));
    }

    @Test
    void malformedOrExcessiveEditsDoNotTriggerAnUnboundedInvalidation() {
        assertNull(ProjectionEdit.parse("/fill 1 2 3", origin));
        assertNull(ProjectionEdit.parse("/setblock ^ ^ ^1 stone", origin));
        assertNull(ProjectionEdit.parse("/say fill 0 0 0 0 0 0 stone", origin));
        assertNull(ProjectionEdit.parse("/setblock 0 ~2147483647 0 stone", origin));
        var tracker = new WorldChangeTracker();
        ProjectionEdit.parse("fill -29999999 0 0 29999999 0 0 stone", origin).invalidate(tracker, world);
        ProjectionEdit.parse("fill -2147483648 0 0 2147483647 0 0 air", origin).invalidate(tracker, world);
        assertEquals(0, tracker.currentVersion());
    }
}
