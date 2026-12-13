package art.arcane.wormholes.modded;

import art.arcane.wormholes.door.DoorItemIdentity;
import art.arcane.wormholes.door.DoorOpenState;
import art.arcane.wormholes.door.DoorPosition;
import art.arcane.wormholes.door.PlacedDoorEndpoint;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.*;

public class MinecraftDoorPreviewTest {
    private final MinecraftDoorPreview previews = new MinecraftDoorPreview();
    private final PlacedDoorEndpoint source = door();
    private final PlacedDoorEndpoint exit = door();

    private static PlacedDoorEndpoint door() {
        return new PlacedDoorEndpoint(new DoorPosition(UUID.randomUUID(), "minecraft:overworld", 10, 70, 20),
            DoorItemIdentity.publicDoor(UUID.randomUUID()));
    }

    @Test
    public void releasesOnlyItsOwnOpenCycleWhenTheSourceCloses() {
        List<Long> closed = new ArrayList<>();
        previews.opened(source, exit, 7L);
        previews.releaseClosed(d -> true, (d, token) -> fail());
        previews.releaseClosed(exit::equals, (d, token) -> {
            assertEquals(exit, d);
            closed.add(token);
        });
        previews.releaseClosed(exit::equals, (d, token) -> fail());
        assertEquals(List.of(7L), closed);
    }

    @Test
    public void aManuallyClosedExitIsNoLongerOursToClose() {
        previews.opened(source, exit, 4L);
        previews.releaseClosed(source::equals, (d, token) -> fail());
        previews.releaseClosed(exit::equals, (d, token) -> fail());
    }

    @Test
    public void contactDoorsAndSelfLinksNeverSwing() {
        assertTrue(MinecraftDoorPreview.follows(source, exit));
        assertFalse(MinecraftDoorPreview.follows(source, source));
        assertFalse(MinecraftDoorPreview.follows(source.withOpenState(DoorOpenState.CLOSED), exit));
        assertFalse(MinecraftDoorPreview.follows(source, exit.withOpenState(DoorOpenState.CLOSED)));
    }
}
