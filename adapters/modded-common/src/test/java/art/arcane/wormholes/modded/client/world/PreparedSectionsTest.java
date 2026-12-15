package art.arcane.wormholes.modded.client.world;

import art.arcane.wormholes.modded.MinecraftTestBase;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.core.SectionPos;
import org.junit.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.*;
import static org.mockito.Mockito.mock;

public class PreparedSectionsTest extends MinecraftTestBase {
    private final SectionPos landing = SectionPos.of(-231, -3, 17);
    private final ViewArea area = mock(ViewArea.class);

    private PreparedSections destination(int height) {
        PreparedSections sections = new PreparedSections();
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                for (int y = 0; y < height; y++) {
                    sections.add(SectionPos.asLong(landing.x() + x, landing.y() + y - height / 2, landing.z() + z));
                }
            }
        }
        sections.order(landing);
        return sections;
    }

    @Test
    public void startsAtTheLandingAndSubmitsEveryLayerWithoutRescanningThePrefix() {
        for (int height : new int[]{1, 9, 24}) {
            PreparedSections sections = destination(height);
            Set<Long> scheduled = new HashSet<>();
            int ticks = 0;
            assertEquals(landing.asLong(), sections.nodes().getLong(0));
            while (!sections.submitted(area)) {
                int before = scheduled.size();
                sections.submit(area, 8, 0, (key, origin, submitted) -> {
                    assertFalse(submitted);
                    assertEquals(SectionPos.of(key).origin(), origin);
                    assertTrue(scheduled.add(key));
                    return true;
                });
                assertTrue(scheduled.size() > before);
                assertTrue(scheduled.size() - before <= 16);
                ticks++;
            }
            assertEquals(height * 9, scheduled.size());
            assertEquals((height * 9 + 15) / 16, ticks);
        }
    }

    @Test
    public void accountsForBusyWorkersAndQueuedWorkWithoutLosingTheNextSection() {
        PreparedSections sections = destination(9);
        PreparedSections.Build blocked = (key, origin, submitted) -> {
            throw new AssertionError("queued while saturated");
        };
        sections.submit(area, 0, 0, blocked);
        sections.submit(area, 5, 10, blocked);
        assertFalse(sections.submitted(area));
        Set<Long> submitted = new HashSet<>();
        sections.submit(area, 6, 11, (key, origin, repeat) -> submitted.add(key));
        assertEquals(Set.of(landing.asLong()), submitted);
        sections.submit(area, 3, 0, (key, origin, repeat) -> {
            assertFalse(repeat);
            assertTrue(submitted.add(key));
            return true;
        });
        assertEquals(10, submitted.size());
    }

    @Test
    public void aReloadStartsOverEvenWhenTheOldQueueWasEmpty() {
        PreparedSections sections = destination(1);
        sections.submit(area, 8, 0, (node, origin, repeat) -> true);
        assertTrue(sections.submitted(area));
        ViewArea replacement = mock(ViewArea.class);
        assertFalse(sections.submitted(replacement));
        sections.submit(replacement, 5, 9, (node, origin, repeat) -> {
            assertFalse(repeat);
            assertEquals(landing.asLong(), node);
            return true;
        });
        assertFalse(sections.submitted(replacement));
        assertFalse(sections.submitted(area));
    }

    @Test
    public void emptyWorldNeedsNoWorkerOrUpload() {
        PreparedSections sections = destination(0);
        sections.submit(area, 0, 0, (node, origin, repeat) -> {
            throw new AssertionError("compiled air");
        });
        assertTrue(sections.submitted(area));
    }
}
