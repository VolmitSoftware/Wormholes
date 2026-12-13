package art.arcane.wormholes.modded.client;

import art.arcane.optics.aperture.ApertureCoating;
import art.arcane.optics.math.BlockBox;
import art.arcane.optics.render.ViewStyle;
import art.arcane.optics.stream.Brick;
import art.arcane.optics.stream.BrickCodec;
import art.arcane.optics.stream.PlateSectionBox;
import art.arcane.optics.stream.SectionBiomes;
import art.arcane.optics.stream.ViewStreamCapability;
import art.arcane.optics.stream.ViewStreamLimits;
import art.arcane.optics.stream.ViewStreamMessage;
import art.arcane.wormholes.modded.MinecraftTestBase;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ClientViewMemoryTest extends MinecraftTestBase {
    private static final int STATES = 16;
    private static final String[] BLOCKS = {
        "minecraft:stone", "minecraft:dirt", "minecraft:cobblestone", "minecraft:oak_planks", "minecraft:sand", "minecraft:gravel",
        "minecraft:gold_ore", "minecraft:iron_ore", "minecraft:coal_ore", "minecraft:oak_log", "minecraft:glass", "minecraft:lapis_ore",
        "minecraft:sandstone", "minecraft:white_wool", "minecraft:bricks", "minecraft:bookshelf"
    };
    private static final long CONTENT_BYTES = 16L * 1024L * 1024L;

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void plateLargerThanAMemoryCapIsKeptAndNeverRefused() throws Exception {
        ClientViewHarness harness = new ClientViewHarness(cappedConfig(), ClientViewHarness.PLATE_CAPS);
        harness.receive(palette(), 0);
        harness.receive(new ViewStreamMessage.Portal(ClientViewHarness.PORTAL_KEY, 1, ClientViewHarness.geometry(), ApertureCoating.NONE,
            ViewStyle.NONE), 0);
        BlockBox cells = new BlockBox(-8, 56, 0, 256, 256, 256);
        PlateSectionBox sections = PlateSectionBox.snap(cells);
        harness.receive(new ViewStreamMessage.PlateBegin(ClientViewHarness.PORTAL_KEY, 1, sections, cells, ClientViewHarness.STONE_ID,
            sections.brickCount(), null), 0);
        List<Brick> batch = new ArrayList<>();
        for (int index = 0; index < sections.brickCount(); index++) {
            batch.add(noisy(index, index));
            if (batch.size() == 128 || index == sections.brickCount() - 1) {
                harness.receive(new ViewStreamMessage.PlateBricks(ClientViewHarness.PORTAL_KEY, 1, List.copyOf(batch)), 0);
                batch.clear();
            }
        }
        harness.receive(new ViewStreamMessage.PlateEnd(ClientViewHarness.PORTAL_KEY, 1), ViewStreamLimits.FLAG_LAST);
        harness.tick(ClientViewHarness.EYE_X, ClientViewHarness.EYE_Y, ClientViewHarness.EYE_Z);

        assertTrue("plate bytes " + harness.session.plates().bytes(), harness.session.plates().bytes() > CONTENT_BYTES);
        assertFalse(harness.sent.stream().anyMatch(message -> message instanceof ViewStreamMessage.PlateRefused));
        assertEquals(0, harness.session.plates().refusedPlates());
        assertEquals(1, harness.session.plates().size());
        assertNotNull(harness.session.portal(ClientViewHarness.PORTAL_KEY).content());
    }

    @Test
    public void meshSectionsBeyondAMemoryCapKeepThePortalStreaming() throws Exception {
        ClientViewHarness harness = new ClientViewHarness(cappedConfig(), ViewStreamCapability.ALL);
        harness.receive(palette(), 0);
        harness.receive(new ViewStreamMessage.Portal(1, 1, ClientViewHarness.geometry(), ApertureCoating.NONE, ViewStyle.NONE), 0);
        harness.receive(new ViewStreamMessage.MeshBegin(1, 1, new BlockBox(-128, 0, -128, 256, 256, 256), 4096, 0), 0);
        int sent = 0;
        for (int sectionY = 0; sectionY < 12; sectionY++) {
            for (int sectionX = -8; sectionX < 8; sectionX++) {
                for (int sectionZ = -8; sectionZ < 8; sectionZ++) {
                    harness.receive(new ViewStreamMessage.MeshSection(1, 1, sectionX, sectionY, sectionZ, 1, ClientViewHarness.STONE_ID,
                        lit(noisy(0, sent), sent), SectionBiomes.NONE), 0);
                    sent++;
                    if (sent % 256 == 0) {
                        harness.tick(ClientViewHarness.EYE_X, ClientViewHarness.EYE_Y, ClientViewHarness.EYE_Z);
                    }
                }
            }
        }
        harness.tick(ClientViewHarness.EYE_X, ClientViewHarness.EYE_Y, ClientViewHarness.EYE_Z);

        assertTrue("mesh bytes " + harness.session.meshes().bytes(), harness.session.meshes().bytes() > CONTENT_BYTES);
        assertFalse(harness.sent.stream().anyMatch(message -> message instanceof ViewStreamMessage.PlateRefused));
        assertNull(harness.session.meshFailure(1));
        assertNotNull(harness.session.portal(1));
        assertEquals(sent, harness.session.meshes().view(1).sectionKeys().size());
        assertEquals(ClientViewSession.State.CLIENT_VIEW, harness.session.state());
    }

    private WormholesClientConfig cappedConfig() throws IOException {
        Path directory = folder.newFolder("config").toPath();
        Files.writeString(directory.resolve(WormholesClientConfig.FILE_NAME), "max-plate-memory-mb = 16\n", StandardCharsets.UTF_8);
        return WormholesClientConfig.load(directory);
    }

    private static ViewStreamMessage.Palette palette() {
        List<ViewStreamMessage.PaletteEntry> entries = new ArrayList<>();
        for (int index = 0; index < STATES; index++) {
            entries.add(new ViewStreamMessage.PaletteEntry(ClientViewHarness.STONE_ID + index, BLOCKS[index]));
        }
        return new ViewStreamMessage.Palette(entries);
    }

    private static Brick noisy(int brickIndex, int salt) {
        int[] cells = new int[ViewStreamLimits.BRICK_CELLS];
        for (int index = 0; index < cells.length; index++) {
            cells[index] = ClientViewHarness.STONE_ID + Math.floorMod(index * 31 + salt, STATES);
        }
        return BrickCodec.pack(brickIndex, cells);
    }

    private static Brick lit(Brick brick, int salt) {
        byte[] block = new byte[ViewStreamLimits.LIGHT_NIBBLE_BYTES];
        byte[] sky = new byte[ViewStreamLimits.LIGHT_NIBBLE_BYTES];
        for (int index = 0; index < block.length; index++) {
            block[index] = (byte) (index * 7 + salt);
            sky[index] = (byte) (index * 13 + salt);
        }
        return brick.withLight(block, sky);
    }
}
