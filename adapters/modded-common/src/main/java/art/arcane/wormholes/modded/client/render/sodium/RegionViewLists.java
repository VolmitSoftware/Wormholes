package art.arcane.wormholes.modded.client.render.sodium;

import net.caffeinemc.mods.sodium.client.model.quad.properties.ModelQuadFacing;
import net.caffeinemc.mods.sodium.client.render.chunk.lists.ChunkRenderList;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.DefaultTerrainRenderPasses;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.TerrainRenderPass;

import java.util.ArrayList;
import java.util.List;

/**
 * One region's render lists and draw batches for the portal views, kept from frame to frame. Iris swaps in a second list
 * per region for its shadow pass, so a view's own list belongs to its slot and to the list it stands in for.
 */
public final class RegionViewLists {
    private static final int BATCH_CAPACITY = ModelQuadFacing.COUNT * RenderRegion.REGION_SIZE + 1;

    private final RenderRegion region;
    private final List<ViewList> views = new ArrayList<>();

    public RegionViewLists(RenderRegion region) {
        this.region = region;
    }

    public ChunkRenderList list(int slot, ChunkRenderList base) {
        return view(slot, base).list;
    }

    /** The view's {@code MultiDrawBatch} for {@code pass}. Its type differs between Sodium versions, see SodiumDrawBatch. */
    public Object batch(int slot, ChunkRenderList base, TerrainRenderPass pass) {
        return view(slot, base).batch(passIndex(pass)).batch();
    }

    /** Clears the batches drawn from {@code list}; false when it is not a list of a view. */
    public boolean listChanged(ChunkRenderList list) {
        for (ViewList view : views) {
            if (view.list == list) {
                view.clear();
                return true;
            }
        }
        return false;
    }

    public void passChanged(TerrainRenderPass pass) {
        int index = passIndex(pass);
        for (ViewList view : views) {
            view.clear(index);
        }
    }

    public void geometryChanged() {
        for (ViewList view : views) {
            view.clear();
        }
    }

    public void delete() {
        for (ViewList view : views) {
            view.delete();
        }
        views.clear();
    }

    private ViewList view(int slot, ChunkRenderList base) {
        if (slot < 1) {
            throw new IllegalArgumentException("No portal view is open at slot " + slot);
        }
        // Sodium asks for the list of every visible section, so this loop must not allocate an iterator.
        for (int index = 0; index < views.size(); index++) {
            ViewList view = views.get(index);
            if (view.slot == slot && view.base == base) {
                return view;
            }
        }
        ViewList created = new ViewList(slot, base, new ChunkRenderList(region));
        views.add(created);
        return created;
    }

    // Sodium's own lookup is missing in 0.9.1.
    private static int passIndex(TerrainRenderPass pass) {
        TerrainRenderPass[] passes = DefaultTerrainRenderPasses.ALL;
        for (int index = 0; index < passes.length; index++) {
            if (passes[index] == pass) {
                return index;
            }
        }
        throw new IllegalArgumentException("Unknown terrain pass " + pass);
    }

    private static final class ViewList {
        private final int slot;
        private final ChunkRenderList base;
        private final ChunkRenderList list;
        private final SodiumDrawBatch[] batches = new SodiumDrawBatch[DefaultTerrainRenderPasses.ALL.length];

        private ViewList(int slot, ChunkRenderList base, ChunkRenderList list) {
            this.slot = slot;
            this.base = base;
            this.list = list;
        }

        private SodiumDrawBatch batch(int pass) {
            if (batches[pass] == null) {
                batches[pass] = SodiumDrawBatch.create(BATCH_CAPACITY);
            }
            return batches[pass];
        }

        private void clear(int pass) {
            if (batches[pass] != null) {
                batches[pass].clear();
            }
        }

        private void clear() {
            for (int pass = 0; pass < batches.length; pass++) {
                clear(pass);
            }
        }

        private void delete() {
            for (SodiumDrawBatch batch : batches) {
                if (batch != null) {
                    batch.delete();
                }
            }
        }
    }
}
