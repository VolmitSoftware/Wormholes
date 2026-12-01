package art.arcane.wormholes.modded.client;

import art.arcane.optics.math.BlockBox;
import art.arcane.optics.stream.Brick;
import art.arcane.optics.stream.SectionBiomes;
import art.arcane.optics.stream.ViewStreamLimits;
import art.arcane.optics.stream.ViewStreamMessage;
import art.arcane.optics.stream.ViewStreamProtocolException;
import art.arcane.wormholes.modded.MinecraftTestBase;
import net.minecraft.core.registries.BuiltInRegistries;
import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class ClientMeshNeighborsTest extends MinecraftTestBase {
    private static final int STONE = 3;
    private static final int DIRT = 4;
    private static final int CAVE_AIR = 5;

    @Test
    public void unlitAirOfAnyKindReadsLikeAMissingSection() throws Exception {
        ClientMeshSections store = store();
        ClientMeshSections.Section air = section(store, Brick.empty(0));
        ClientMeshSections.Section caveAir = section(store, Brick.single(0, CAVE_AIR));
        assertTrue(air.empty());
        assertTrue(caveAir.empty());
        assertEquals(0, air.reach());
        assertEquals(0, ClientMeshSections.neighborChanges(null, air, ClientMeshSections.NEIGHBORS));
        assertEquals(0, ClientMeshSections.neighborChanges(null, caveAir, ClientMeshSections.NEIGHBORS));
        assertEquals(0, ClientMeshSections.neighborChanges(air, null, ClientMeshSections.NEIGHBORS));
    }

    @Test
    public void litAirChangesTheLightEveryReaderSampled() throws Exception {
        ClientMeshSections store = store();
        byte[] bright = new byte[ViewStreamLimits.LIGHT_NIBBLE_BYTES];
        Arrays.fill(bright, (byte) 0xFF);
        ClientMeshSections.Section lit = section(store, Brick.empty(0).withLight(new byte[ViewStreamLimits.LIGHT_NIBBLE_BYTES], bright));
        assertTrue(lit.empty());
        assertEquals(ClientMeshSections.NEIGHBORS, ClientMeshSections.neighborChanges(null, lit, ClientMeshSections.NEIGHBORS));
        assertEquals(bit(0, -1, 0), ClientMeshSections.neighborChanges(null, lit, bit(0, -1, 0)));
    }

    @Test
    public void solidArrivalChangesEveryReader() throws Exception {
        ClientMeshSections.Section stone = section(store(), Brick.single(0, STONE));
        assertFalse(stone.empty());
        assertEquals(ClientMeshSections.NEIGHBORS, ClientMeshSections.neighborChanges(null, stone, ClientMeshSections.NEIGHBORS));
        assertEquals(ClientMeshSections.NEIGHBORS, ClientMeshSections.neighborChanges(stone, null, ClientMeshSections.NEIGHBORS));
    }

    @Test
    public void editsReachTwoCellsIntoTheNeighborsSharingTheirFaceEdgeOrCorner() throws Exception {
        ClientMeshSections store = store();
        ClientMeshSections.Section stone = section(store, Brick.single(0, STONE));
        assertEquals(0, edit(store, stone, 8, 8, 8));
        assertEquals(0, edit(store, stone, 13, 8, 8));
        assertEquals(bit(1, 0, 0), edit(store, stone, 14, 8, 8));
        assertEquals(bit(1, 0, 0), edit(store, stone, 15, 8, 8));
        assertEquals(bit(-1, 0, 0), edit(store, stone, 1, 8, 8));
        assertEquals(bit(0, 0, -1), edit(store, stone, 8, 8, 0));
        assertEquals(bit(1, 0, 0) | bit(0, -1, 0) | bit(1, -1, 0), edit(store, stone, 14, 1, 8));
        assertEquals(bit(1, 0, 0) | bit(0, 1, 0) | bit(0, 0, 1) | bit(1, 1, 0) | bit(1, 0, 1) | bit(0, 1, 1) | bit(1, 1, 1),
            edit(store, stone, 15, 15, 15));
        ClientMeshSections.Section edited = section(store, cells(STONE, DIRT, 15, 8, 8));
        assertEquals(0, ClientMeshSections.neighborChanges(stone, edited, bit(-1, 0, 0)));
        assertEquals(0, ClientMeshSections.neighborChanges(stone, stone, ClientMeshSections.NEIGHBORS));
    }

    @Test
    public void reachCoversOnlyNeighborsNearANonAirCell() throws Exception {
        ClientMeshSections store = store();
        assertEquals(ClientMeshSections.NEIGHBORS, section(store, Brick.single(0, STONE)).reach());
        assertEquals(0, section(store, cells(0, STONE, 8, 8, 8)).reach());
        assertEquals(bit(-1, 0, 0), section(store, cells(0, STONE, 0, 8, 8)).reach());
        assertEquals(bit(-1, 0, 0), section(store, cells(0, STONE, 1, 8, 8)).reach());
        assertEquals(0, section(store, cells(0, STONE, 2, 8, 8)).reach());
        assertEquals(bit(0, 1, 0) | bit(0, 0, -1) | bit(0, 1, -1), section(store, cells(0, STONE, 8, 15, 0)).reach());
    }

    @Test
    public void previousKeepsWhatTheSectionShowedBeforeItsFirstUnsettledChange() throws Exception {
        ClientMeshSections store = store();
        BlockBox bounds = new BlockBox(-64, -64, -64, 128, 128, 128);
        store.begin(7, 1, bounds, 64);
        store.put(new ViewStreamMessage.MeshSection(7, 1, 0, 0, 0, 1, STONE, Brick.single(0, STONE), SectionBiomes.NONE));
        ClientMeshSections.View view = store.view(7);
        assertTrue(view.changed().contains(0L));
        assertNull(view.previous(0L));
        store.put(new ViewStreamMessage.MeshSection(7, 1, 0, 0, 0, 2, STONE, Brick.single(0, DIRT), SectionBiomes.NONE));
        assertNull(view.previous(0L));
        ClientMeshSections.Section settled = view.section(0L);
        view.changed().clear();
        assertNull(view.previous(0L));
        store.put(new ViewStreamMessage.MeshSection(7, 1, 0, 0, 0, 3, STONE, Brick.single(0, STONE), SectionBiomes.NONE));
        assertSame(settled, view.previous(0L));
        assertTrue(store.drop(7, 1, 0, 0, 0));
        assertSame(settled, view.previous(0L));
        assertNull(view.section(0L));
    }

    private static int edit(ClientMeshSections store, ClientMeshSections.Section before, int x, int y, int z)
        throws ViewStreamProtocolException {
        return ClientMeshSections.neighborChanges(before, section(store, cells(STONE, DIRT, x, y, z)), ClientMeshSections.NEIGHBORS);
    }

    private static int bit(int x, int y, int z) {
        return 1 << (y + 1) * 9 + (z + 1) * 3 + x + 1;
    }

    private static Brick cells(int background, int block, int... coordinates) {
        long[] indices = new long[Brick.packedLongs(1)];
        for (int index = 0; index < coordinates.length; index += 3) {
            int cell = coordinates[index + 1] << 8 | coordinates[index + 2] << 4 | coordinates[index];
            indices[cell >>> 6] |= 1L << (cell & 63);
        }
        return new Brick(0, Brick.Encoding.PALETTED, 1, 0, 0, new int[] {background, block}, indices, null, null, null);
    }

    private static ClientMeshSections.Section section(ClientMeshSections store, Brick brick) throws ViewStreamProtocolException {
        return store.localSection(new ViewStreamMessage.MeshSection(7, 1, 0, 0, 0, 1, STONE, brick, SectionBiomes.NONE));
    }

    private static ClientMeshSections store() throws ViewStreamProtocolException {
        ClientPalette palette = new ClientPalette(BuiltInRegistries.BLOCK);
        palette.apply(new ViewStreamMessage.Palette(List.of(new ViewStreamMessage.PaletteEntry(STONE, "minecraft:stone"),
            new ViewStreamMessage.PaletteEntry(DIRT, "minecraft:dirt"), new ViewStreamMessage.PaletteEntry(CAVE_AIR, "minecraft:cave_air"))));
        return new ClientMeshSections(palette, 1024 * 1024);
    }
}
