package art.arcane.wormholes.modded.client.render.sodium;

import me.jellysquid.mods.sodium.client.render.chunk.lists.ChunkRenderList;
import me.jellysquid.mods.sodium.client.render.chunk.region.RenderRegion;

import java.util.ArrayList;
import java.util.List;

/** One region's render lists for the portal views, one per slot, kept from frame to frame. */
public final class RegionViewLists {
    private final RenderRegion region;
    private final List<ChunkRenderList> lists = new ArrayList<>();

    public RegionViewLists(RenderRegion region) {
        this.region = region;
    }

    public ChunkRenderList list(int slot) {
        if (slot < 1) {
            throw new IllegalArgumentException("No portal view is open at slot " + slot);
        }
        while (lists.size() < slot) {
            lists.add(new ChunkRenderList(region));
        }
        return lists.get(slot - 1);
    }
}
