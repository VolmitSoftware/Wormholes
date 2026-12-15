package art.arcane.wormholes.modded.client.world;

import art.arcane.wormholes.modded.client.PreparedChunkColumns;
import art.arcane.wormholes.modded.client.render.WormholesRenderers;
import art.arcane.wormholes.network.client.ArrivalMessage;
import art.arcane.wormholes.modded.client.render.sodium.SodiumArrivalTerrain;
import art.arcane.wormholes.modded.client.render.iris.IrisPipelines;
import art.arcane.wormholes.modded.mixin.client.VanillaTerrainRendererAccess;
import art.arcane.wormholes.modded.mixin.client.ArrivalDispatcherAccess;
import art.arcane.wormholes.modded.mixin.client.ArrivalViewAreaAccess;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.RenderRegionCache;
import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.Vec3;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReferenceArray;

public final class PreparedTerrainRenderer {
    private static final boolean SODIUM = WormholesRenderers.installed(WormholesRenderers.SODIUM);
    private static final boolean IRIS = WormholesRenderers.installed(WormholesRenderers.IRIS);

    private final ClientLevel level;
    private final Vec3 camera;
    private final int centerX;
    private final int centerZ;
    private final int renderRadius;
    private final PreparedSections required = new PreparedSections();
    private boolean initialized;
    private long allocated;

    public PreparedTerrainRenderer(ClientLevel level, ArrivalMessage.Prepare prepare) {
        this.level = level;
        camera = new Vec3(prepare.arrival().x(), prepare.arrival().y(), prepare.arrival().z());
        centerX = prepare.centerX();
        centerZ = prepare.centerZ();
        renderRadius = prepare.renderRadius();
    }

    public void prepare() {
        if (!initialized) {
            collectSections();
            required.order(SectionPos.of(camera));
            initialized = true;
        }
        if (SODIUM) {
            ClientWorldLoader.prepareArrivalTerrain(level, camera);
            allocated = SodiumArrivalTerrain.bytes(renderer());
            return;
        }
        LevelRenderer renderer = renderer();
        SectionRenderDispatcher dispatcher = ((VanillaTerrainRendererAccess) renderer).wormholes$terrainDispatcher();
        var area = ((VanillaTerrainRendererAccess) renderer).wormholes$viewArea();
        if (area == null || dispatcher == null) {
            return;
        }
        if (!required.bound(area)) {
            area.repositionCamera(SectionPos.of(camera));
            dispatcher.setCameraPosition(camera);
        }
        RenderRegionCache regions = new RenderRegionCache();
        required.submit(area, dispatcher.getFreeBufferCount(), dispatcher.getCompileQueueSize(), (section, origin, submitted) -> {
            var render = ((ArrivalViewAreaAccess) area).wormholes$arrivalSection(origin);
            if (render == null || render.getSectionNode() != section) {
                throw new IllegalStateException("Prepared arrival section is outside the renderer view area");
            }
            if (render.getSectionMesh() != CompiledSectionMesh.UNCOMPILED || submitted && !render.isDirty()) {
                return false;
            }
            render.rebuildSectionAsync(regions);
            render.setNotDirty();
            return true;
        });
        dispatcher.lock();
        try {
            dispatcher.uploadGlobalGeomBuffersToGPU();
            allocated = vanillaBytes(renderer);
        } finally {
            dispatcher.unlock();
        }
        ClientWorldLoader.worldRenderer(level).rendered();
    }

    public boolean ready() {
        if (!initialized || IRIS && !IrisPipelines.arrivalReady(level)) {
            return false;
        }
        if (SODIUM) {
            return SodiumArrivalTerrain.ready(renderer(), required.nodes());
        }
        LevelRenderer renderer = renderer();
        var area = ((VanillaTerrainRendererAccess) renderer).wormholes$viewArea();
        var dispatcher = ((VanillaTerrainRendererAccess) renderer).wormholes$terrainDispatcher();
        if (dispatcher == null || !dispatcher.isQueueEmpty() || !required.submitted(area)) {
            return false;
        }
        for (int i = 0; i < required.nodes().size(); i++) {
            long section = required.nodes().getLong(i);
            var render = ((ArrivalViewAreaAccess) area).wormholes$arrivalSection(required.origin(i));
            if (render == null || render.getSectionNode() != section || !uploaded(render.getSectionMesh())) {
                return false;
            }
        }
        return true;
    }

    public long bytes() {
        return allocated;
    }

    public void rebind(ClientLevel target) {
        if (!ready()) {
            throw new IllegalStateException("Arrival renderer is still building terrain");
        }
        if (SODIUM) {
            SodiumArrivalTerrain.rebind(renderer(), target);
        } else {
            ((ArrivalViewAreaAccess) ((VanillaTerrainRendererAccess) renderer()).wormholes$viewArea()).wormholes$arrivalLevel(target);
            ((ArrivalDispatcherAccess) ((VanillaTerrainRendererAccess) renderer()).wormholes$terrainDispatcher()).wormholes$arrivalLevel(target);
        }
    }

    public void adoptChunks(ClientLevel target) {
        if (SODIUM) {
            SodiumArrivalTerrain.adoptChunks(renderer(), target);
        }
    }

    private LevelRenderer renderer() {
        return ClientWorldLoader.worldRenderer(level).renderer();
    }

    private void collectSections() {
        AtomicReferenceArray<LevelChunk> columns = ((PreparedChunkColumns) level.getChunkSource()).wormholes$columns();
        for (int index = 0; index < columns.length(); index++) {
            LevelChunk chunk = columns.get(index);
            if (chunk == null || Math.abs(chunk.getPos().x() - centerX) > renderRadius
                || Math.abs(chunk.getPos().z() - centerZ) > renderRadius) {
                continue;
            }
            LevelChunkSection[] sections = chunk.getSections();
            for (int section = 0; section < sections.length; section++) {
                if (!sections[section].hasOnlyAir()) {
                    required.add(SectionPos.asLong(chunk.getPos().x(), level.getSectionYFromSectionIndex(section), chunk.getPos().z()));
                }
            }
        }
    }

    static boolean uploaded(SectionMesh mesh) {
        if (mesh == CompiledSectionMesh.UNCOMPILED) {
            return false;
        }
        if (mesh == CompiledSectionMesh.EMPTY) {
            return true;
        }
        if (!(mesh instanceof CompiledSectionMesh compiled)) {
            return false;
        }
        for (ChunkSectionLayer layer : ChunkSectionLayer.values()) {
            if (!compiled.isEmpty(layer) && (!compiled.isVertexBufferUploaded(layer) || !compiled.isIndexBufferUploaded(layer))) {
                return false;
            }
        }
        return true;
    }

    private long vanillaBytes(LevelRenderer renderer) {
        long bytes = 0L;
        Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (int i = 0; i < required.nodes().size(); i++) {
            BlockPos origin = required.origin(i);
            SectionRenderDispatcher.RenderSection render = ((ArrivalViewAreaAccess) ((VanillaTerrainRendererAccess) renderer).wormholes$viewArea()).wormholes$arrivalSection(origin);
            if (render == null || !uploaded(render.getSectionMesh())) {
                continue;
            }
            for (ChunkSectionLayer layer : ChunkSectionLayer.values()) {
                if (render.getSectionMesh().isEmpty(layer)) {
                    continue;
                }
                SectionRenderDispatcher.RenderSectionBufferSlice buffers = ((VanillaTerrainRendererAccess) renderer).wormholes$terrainDispatcher()
                    .getRenderSectionSlice(render.getSectionMesh(), layer);
                if (seen.add(buffers.vertexBuffer())) {
                    bytes += buffers.vertexBuffer().size();
                }
                if (buffers.indexBuffer() != null && seen.add(buffers.indexBuffer())) {
                    bytes += buffers.indexBuffer().size();
                }
            }
        }
        return bytes;
    }
}
