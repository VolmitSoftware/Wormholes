package art.arcane.wormholes.modded.client.render.sodium;

import art.arcane.wormholes.modded.MinecraftTestBase;
import net.caffeinemc.mods.sodium.client.model.quad.properties.ModelQuadFacing;
import net.caffeinemc.mods.sodium.client.render.chunk.lists.ChunkRenderList;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.DefaultTerrainRenderPasses;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.TerrainRenderPass;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

public class RegionViewListsTest extends MinecraftTestBase {
    private static final int CAPACITY = ModelQuadFacing.COUNT * 256 + 1;
    private static final TerrainRenderPass SOLID = DefaultTerrainRenderPasses.SOLID;
    private static final TerrainRenderPass TRANSLUCENT = DefaultTerrainRenderPasses.TRANSLUCENT;

    private final List<SodiumDrawBatch> created = new ArrayList<>();
    private MockedStatic<SodiumDrawBatch> factory;
    private RegionViewLists views;
    private ChunkRenderList main;
    private ChunkRenderList shadow;

    @Before
    public void setUp() {
        RenderRegion region = mock(RenderRegion.class);
        views = new RegionViewLists(region);
        main = new ChunkRenderList(region);
        shadow = new ChunkRenderList(region);
        factory = mockStatic(SodiumDrawBatch.class);
        factory.when(() -> SodiumDrawBatch.create(CAPACITY)).thenAnswer(call -> create());
    }

    @After
    public void tearDown() {
        factory.close();
    }

    @Test
    public void aViewKeepsItsListForItsSlotAndBase() {
        ChunkRenderList first = views.list(1, main);
        assertSame(first, views.list(1, main));
        assertNotSame(main, first);
        assertNotSame(first, views.list(2, main));
        assertNotSame(first, views.list(1, shadow));
        assertSame(first, views.list(1, main));
        assertTrue(created.isEmpty());
    }

    @Test
    public void slotsBelowOneAndUnknownPassesAreRejected() {
        TerrainRenderPass unknown = mock(TerrainRenderPass.class);
        assertThrows(IllegalArgumentException.class, () -> views.list(0, main));
        assertThrows(IllegalArgumentException.class, () -> views.batch(0, main, SOLID));
        assertThrows(IllegalArgumentException.class, () -> views.batch(1, main, unknown));
        assertTrue(created.isEmpty());
    }

    @Test
    public void everyViewHasOneBatchPerPass() {
        Object solid = views.batch(1, main, SOLID);
        assertSame(solid, views.batch(1, main, SOLID));
        assertNotSame(solid, views.batch(1, main, TRANSLUCENT));
        assertNotSame(solid, views.batch(2, main, SOLID));
        assertNotSame(solid, views.batch(1, shadow, SOLID));
        assertEquals(4, created.size());
    }

    @Test
    public void aRefilledListClearsOnlyItsOwnBatches() {
        SodiumDrawBatch refilled = batch(1, main, SOLID);
        SodiumDrawBatch nested = batch(2, main, SOLID);
        SodiumDrawBatch shadowed = batch(1, shadow, SOLID);
        assertFalse(views.listChanged(main));
        verify(refilled, never()).clear();
        assertTrue(views.listChanged(views.list(1, main)));
        verify(refilled).clear();
        verify(nested, never()).clear();
        verify(shadowed, never()).clear();
    }

    @Test
    public void aChangedPassClearsThatPassInEveryView() {
        SodiumDrawBatch solid = batch(1, main, SOLID);
        SodiumDrawBatch translucent = batch(1, main, TRANSLUCENT);
        SodiumDrawBatch nested = batch(2, main, SOLID);
        views.passChanged(SOLID);
        verify(solid).clear();
        verify(nested).clear();
        verify(translucent, never()).clear();
    }

    @Test
    public void changedGeometryClearsEveryBatch() {
        batch(1, main, SOLID);
        batch(1, shadow, TRANSLUCENT);
        batch(2, main, SOLID);
        views.geometryChanged();
        for (SodiumDrawBatch batch : created) {
            verify(batch).clear();
        }
    }

    @Test
    public void deletingFreesTheBatchesAndForgetsTheViews() {
        ChunkRenderList list = views.list(1, main);
        batch(1, main, SOLID);
        batch(2, main, TRANSLUCENT);
        views.delete();
        for (SodiumDrawBatch batch : created) {
            verify(batch).delete();
        }
        assertFalse(views.listChanged(list));
        assertNotSame(list, views.list(1, main));
    }

    private SodiumDrawBatch batch(int slot, ChunkRenderList base, TerrainRenderPass pass) {
        views.batch(slot, base, pass);
        return created.getLast();
    }

    private SodiumDrawBatch create() {
        SodiumDrawBatch batch = mock(SodiumDrawBatch.class);
        // Sodium's batch class moved between versions, so only the record names it.
        doReturn(mock(SodiumDrawBatch.class.getRecordComponents()[0].getType())).when(batch).batch();
        created.add(batch);
        return batch;
    }
}
