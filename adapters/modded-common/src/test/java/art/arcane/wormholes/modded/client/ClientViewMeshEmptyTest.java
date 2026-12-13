package art.arcane.wormholes.modded.client;

import art.arcane.optics.aperture.ApertureCoating;
import art.arcane.optics.render.ViewStyle;
import art.arcane.optics.math.BlockBox;
import art.arcane.optics.stream.Brick;
import art.arcane.optics.stream.SectionBiomes;
import art.arcane.optics.stream.ViewStreamCapability;
import art.arcane.optics.stream.ViewStreamMessage;
import art.arcane.wormholes.modded.MinecraftTestBase;
import net.minecraft.core.SectionPos;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ClientViewMeshEmptyTest extends MinecraftTestBase {
    @Test
    public void emptySectionsBecomeKnownAirWithoutAcknowledgements() throws Exception {
        ClientViewHarness harness = new ClientViewHarness(ViewStreamCapability.ALL);
        begin(harness);
        harness.receive(new ViewStreamMessage.MeshEmpty(1, 1, List.of(new ViewStreamMessage.EmptySection(0, 4, 0, 1, 0, 15),
            new ViewStreamMessage.EmptySection(1, 4, 0, 2, 3, 9))), 0);
        harness.tick(1.5, 65.5, 15.5);

        ClientMeshSections.View view = harness.session.meshes().view(1);
        ClientMeshSections.Section open = view.section(SectionPos.asLong(0, 4, 0));
        ClientMeshSections.Section shaded = view.section(SectionPos.asLong(1, 4, 0));
        assertNotNull(open);
        assertNotNull(shaded);
        assertTrue(open.empty());
        assertTrue(open.state(1234).isAir());
        assertEquals(15, open.light(true, 1234));
        assertEquals(0, open.light(false, 1234));
        assertEquals(9, shaded.light(true, 0));
        assertEquals(3, shaded.light(false, 4095));
        assertTrue(view.sectionKeys().contains(SectionPos.asLong(1, 4, 0)));
        assertTrue(harness.sent.stream().noneMatch(message -> message instanceof ViewStreamMessage.MeshAck));
        assertEquals(0, harness.tick.protocolFailures());
    }

    @Test
    public void olderEmptySectionsNeverReplaceNewerBlocks() throws Exception {
        ClientViewHarness harness = new ClientViewHarness(ViewStreamCapability.ALL);
        begin(harness);
        harness.receive(new ViewStreamMessage.MeshSection(1, 1, 0, 4, 0, 3, 3, Brick.single(0, 3), SectionBiomes.NONE), 0);
        harness.receive(new ViewStreamMessage.MeshEmpty(1, 1, List.of(new ViewStreamMessage.EmptySection(0, 4, 0, 2, 0, 15))), 0);
        harness.receive(new ViewStreamMessage.MeshEmpty(1, 7, List.of(new ViewStreamMessage.EmptySection(1, 4, 0, 9, 0, 15))), 0);
        harness.tick(1.5, 65.5, 15.5);

        ClientMeshSections.View view = harness.session.meshes().view(1);
        ClientMeshSections.Section section = view.section(SectionPos.asLong(0, 4, 0));
        assertFalse(section.empty());
        assertFalse(section.state(0).isAir());
        assertNull(view.section(SectionPos.asLong(1, 4, 0)));
        assertEquals(0, harness.tick.protocolFailures());
    }

    @Test
    public void emptySectionsNeedTheNegotiatedCapability() throws Exception {
        ClientViewHarness harness = new ClientViewHarness(ViewStreamCapability.ALL & ~ViewStreamCapability.MESH_EMPTY.mask());
        begin(harness);
        harness.receive(new ViewStreamMessage.MeshEmpty(1, 1, List.of(new ViewStreamMessage.EmptySection(0, 4, 0, 1, 0, 15))), 0);
        harness.tick(1.5, 65.5, 15.5);

        ClientMeshSections.View view = harness.session.meshes().view(1);
        assertTrue(view == null || view.section(SectionPos.asLong(0, 4, 0)) == null);
        assertTrue(harness.tick.protocolFailures() > 0);
    }

    @Test
    public void streamDeflateIsOnlyRequestedOverAnUncompressedLink() {
        ClientViewHarness harness = new ClientViewHarness(ViewStreamCapability.ALL);
        long compressed = harness.session.clientCapabilities();
        assertFalse(ViewStreamCapability.LINK_UNCOMPRESSED.in(compressed));
        assertTrue(ViewStreamCapability.MESH_EMPTY.in(compressed));
        harness.session.link(() -> true);
        assertTrue(ViewStreamCapability.LINK_UNCOMPRESSED.in(harness.session.clientCapabilities()));
    }

    private static void begin(ClientViewHarness harness) throws Exception {
        harness.receive(new ViewStreamMessage.Palette(List.of(new ViewStreamMessage.PaletteEntry(3, "minecraft:stone"))), 0);
        harness.receive(new ViewStreamMessage.Portal(1, 1, ClientViewHarness.geometry(), ApertureCoating.NONE, ViewStyle.NONE), 0);
        harness.receive(new ViewStreamMessage.MeshBegin(1, 1, new BlockBox(-16, 48, -16, 48, 48, 48), 27, 0), 0);
    }
}
