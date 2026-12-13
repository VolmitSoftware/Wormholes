package art.arcane.wormholes.modded.client.render.metal;

import com.mojang.logging.LogUtils;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.core.BlockPos;
import org.slf4j.Logger;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Lets every world keep its own renderer inside Metal Shaders' one terrain store.
 * <p>
 * The store keys sections by {@code RenderSection.index}, builds each mesh's draw records for the slot it is first
 * published to, culls every slot it holds on the GPU, and wipes itself whenever any section dispatcher is disposed or any
 * level extractor loses its level. So each renderer's view area is numbered from its own slot range; only the renderer
 * that renders has its slots filled, every other renderer's slots are cleared while the store keeps their meshes; a
 * renderer that starts rendering gets its built meshes published back into its slots; and the wipe runs only when the
 * renderer being torn down is the last one holding slots. A torn-down renderer's own meshes are released section by
 * section by vanilla before its dispatcher is disposed.
 */
public final class MetalTerrainStore {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final ReentrantLock LOCK = new ReentrantLock();
    private static final SectionSlotRanges<LevelRenderer> RANGES = new SectionSlotRanges<LevelRenderer>();
    private static final Map<LevelRenderer, ViewArea> AREAS = new IdentityHashMap<LevelRenderer, ViewArea>();
    private static int constructingBase;
    private static MetalOwnTerrain terrain;
    private static LevelRenderer drawn;
    private static LevelRenderer tearingDown;

    /** Version 26.3 keeps the section storage private. Both versions expose it through the slot mixin. */
    public interface Sections {
        Iterable<SectionRenderDispatcher.RenderSection> wormholes$sections();
    }

    private MetalTerrainStore() {
    }

    /** Reserves the slots of the view area {@code renderer} is about to build; render thread. */
    public static void beginViewArea(LevelRenderer renderer, int renderDistance, int minSectionY, int maxSectionY) {
        int width = renderDistance * 2 + 1;
        int size = width * width * (maxSectionY - minSectionY + 1);
        LOCK.lock();
        try {
            constructingBase = RANGES.allocate(renderer, size);
        } finally {
            LOCK.unlock();
        }
    }

    public static void endViewArea(LevelRenderer renderer, ViewArea area) {
        constructingBase = 0;
        LOCK.lock();
        try {
            if (area.size() != RANGES.size(renderer)) {
                int reserved = RANGES.size(renderer);
                RANGES.release(renderer);
                throw new IllegalStateException("a view area of " + area.size() + " sections was built into " + reserved + " reserved slots");
            }
            AREAS.put(renderer, area);
        } finally {
            LOCK.unlock();
        }
    }

    public static void abandonViewArea(LevelRenderer renderer) {
        constructingBase = 0;
        LOCK.lock();
        try {
            RANGES.release(renderer);
        } finally {
            LOCK.unlock();
        }
    }

    /** The first slot of the view area under construction, added to every section index it creates; render thread. */
    public static int constructingBase() {
        return constructingBase;
    }

    /** A view area released every section and is about to be dropped. */
    public static void released(ViewArea area) {
        LOCK.lock();
        try {
            LevelRenderer owner = null;
            for (Map.Entry<LevelRenderer, ViewArea> entry : AREAS.entrySet()) {
                if (entry.getValue() == area) {
                    owner = entry.getKey();
                    break;
                }
            }
            if (owner != null) {
                AREAS.remove(owner);
                RANGES.release(owner);
            }
        } finally {
            LOCK.unlock();
        }
    }

    /** Entered by the store's publish event, on any thread; {@link #published(int)} leaves. */
    public static void publishing(MetalOwnTerrain store) {
        LOCK.lock();
        terrain = store;
    }

    /** Clears a slot the store just filled for a renderer that is not rendering. */
    public static void published(int slot) {
        try {
            LevelRenderer current = drawn;
            if (current != null && RANGES.owner(slot) != current) {
                terrain.wormholes$clear(slot);
            }
        } finally {
            LOCK.unlock();
        }
    }

    /** {@code renderer} is about to render: its slots are filled and the renderer that rendered before is cleared. */
    public static void drawing(LevelRenderer renderer) {
        if (renderer == drawn) {
            return;
        }
        LOCK.lock();
        try {
            LevelRenderer previous = drawn;
            drawn = renderer;
            MetalOwnTerrain store = terrain;
            if (store == null) {
                return;
            }
            long started = System.nanoTime();
            int cleared = 0;
            for (Map.Entry<LevelRenderer, ViewArea> entry : AREAS.entrySet()) {
                if (entry.getKey() != renderer && (previous == null || entry.getKey() == previous)) {
                    cleared += clear(store, entry.getValue());
                }
            }
            ViewArea area = AREAS.get(renderer);
            int restored = area == null ? 0 : restore(store, area);
            LOGGER.info("Metal terrain store now draws {} restored sections, cleared {} of the previous renderer in {} us", restored, cleared,
                (System.nanoTime() - started) / 1000L);
        } finally {
            LOCK.unlock();
        }
    }

    /** Marks {@code renderer} as the one releasing its terrain until {@link #tornDown}; returns the previous mark. Render thread. */
    public static LevelRenderer tearingDown(LevelRenderer renderer) {
        LevelRenderer previous = tearingDown;
        tearingDown = renderer;
        return previous;
    }

    public static void tornDown(LevelRenderer previous) {
        tearingDown = previous;
    }

    /** Whether the store may release every mesh: nothing but the renderer being torn down holds slots. */
    public static boolean wipes() {
        LOCK.lock();
        try {
            return RANGES.onlyHeldBy(tearingDown);
        } finally {
            LOCK.unlock();
        }
    }

    private static int clear(MetalOwnTerrain store, ViewArea area) {
        int cleared = 0;
        for (SectionRenderDispatcher.RenderSection section : ((Sections) area).wormholes$sections()) {
            if (section.getSectionMesh() != CompiledSectionMesh.UNCOMPILED) {
                store.wormholes$clear(section.index);
                cleared++;
            }
        }
        return cleared;
    }

    private static int restore(MetalOwnTerrain store, ViewArea area) {
        int restored = 0;
        for (SectionRenderDispatcher.RenderSection section : ((Sections) area).wormholes$sections()) {
            SectionMesh mesh = section.getSectionMesh();
            if (mesh != CompiledSectionMesh.UNCOMPILED) {
                BlockPos origin = section.getRenderOrigin();
                store.wormholes$publish(section.index, mesh, origin.getX(), origin.getY(), origin.getZ(),
                    ((MetalSlottedSection) section).wormholes$uploadedTime());
                restored++;
            }
        }
        return restored;
    }
}
