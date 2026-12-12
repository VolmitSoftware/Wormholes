package art.arcane.wormholes.modded.client.render;

import art.arcane.optics.aperture.ApertureCoating;
import art.arcane.optics.render.counters.FramePhase;
import art.arcane.optics.render.table.FrameTable;
import art.arcane.optics.render.table.LightmapAtlas;
import art.arcane.optics.render.table.ProjectionCameraTable;
import art.arcane.optics.render.table.ProjectionCullTable;
import art.arcane.optics.render.table.ProjectionDrawTable;
import art.arcane.optics.render.table.ProjectionLevels;
import art.arcane.optics.render.table.ProjectionMatrix;
import art.arcane.optics.render.table.ProjectionPullTable;
import art.arcane.optics.render.table.ProjectionRow;
import art.arcane.optics.render.table.ProjectionTable;
import art.arcane.optics.render.table.ProjectionTablePacker;
import com.mojang.blaze3d.pipeline.PipelineCache;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.ProjectionType;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.device.DeviceFeatures;
import com.mojang.renderpearl.api.pipeline.IndexType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.core.SectionPos;
import net.minecraft.world.phys.Vec3;
import net.minecraft.client.renderer.state.LightmapRenderState;
import org.joml.Matrix4f;
import org.joml.Vector3fc;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * Draws every planned streamed projection of a frame in place: projections that share a recursion depth share one target,
 * an owner pass records which projection owns each pixel, and each terrain layer of every projection at that depth is one
 * multi-draw whose fragments keep only the pixels their projection owns. Skies, entities, block entities and clouds stay
 * one pass per projection, scissored to its viewport. One composite moves the root level into the portal layer and writes
 * the depth each pixel shows.
 */
final class MergedStreamedRenderer implements AutoCloseable {
    private static final int LIGHTMAP_TEXELS = 6;
    private final MergedTables tables = new MergedTables();
    private final MergedMeshArena terrain = new MergedMeshArena("Merged terrain", DefaultVertexFormat.BLOCK.getVertexSize());
    private final MergedMeshArena rectApertures = new MergedMeshArena("Merged apertures", DefaultVertexFormat.POSITION.getVertexSize());
    private final MergedMeshArena shapedApertures = new MergedMeshArena("Merged shaped apertures", DefaultVertexFormat.POSITION_TEX.getVertexSize());
    private final List<PortalFeatureRenderer> features = new ArrayList<>();
    private final List<OwnerTarget> owners = new ArrayList<>();
    private final List<TextureTarget> skyLayers = new ArrayList<>();
    private GpuTexture keptDepth;
    private GpuTextureView keptDepthView;
    private final ByteBuffer drawConstant = MemoryUtil.memAlloc(MergedPipelines.DRAW_CONSTANT_BYTES);
    private final List<Run> runs = new ArrayList<>();
    private int commandCount;
    private final List<Run> stableRuns = new ArrayList<>();
    private final List<Object> stableSources = new ArrayList<>();
    private long[] stableVersions = new long[0];
    private int[] stableDepths = new int[0];
    private boolean[] stableReflected = new boolean[0];
    private int[] stableDrawRows = new int[0];
    private long[] stableDrawKeys = new long[0];
    private int stableDraws;
    private int stableEpoch = -1;
    private boolean stableInstanced;
    private GpuBuffer emptyIndices;
    private MergedPipelines pipelines;
    private GpuTexture lightmapAtlas;
    private GpuTextureView lightmapAtlasView;
    private int lightmapSlots;

    /**
     * Whether this device can draw a layer of every projection as one multi-draw that tells each sub-draw its index;
     * without it each sub-draw is its own draw inside the same passes.
     */
    private static boolean instanced() {
        DeviceFeatures features = RenderSystem.getDevice().getDeviceInfo().features();
        return features.drawIndirect() && features.multiDrawIndirect() && features.nonZeroFirstInstance() && features.shaderDrawParameters();
    }

    /** Pipelines for targets of {@code colorFormat}; false when they cannot compile here. */
    boolean prepare(GpuFormat colorFormat) {
        if (pipelines != null && pipelines.colorFormat() != colorFormat) {
            pipelines.close();
            pipelines = null;
        }
        if (pipelines == null) {
            pipelines = new MergedPipelines(colorFormat, instanced());
        }
        return pipelines.prepare();
    }

    /** The feature renderer of row {@code row}; each row keeps its own so every row's features are prepared before any pass. */
    PortalFeatureRenderer features(int row) {
        while (features.size() <= row) {
            features.add(new PortalFeatureRenderer());
        }
        return features.get(row);
    }

    /**
     * Draws the frame's projections, rows in row order and grouped by depth, into the portal layer's colour and the view
     * depth target's depth. The projection table already holds the rows.
     */
    void render(Frame frame) {
        List<MergedProjection> rows = frame.rows();
        int[] depths = new int[rows.size()];
        for (int row = 0; row < rows.size(); row++) {
            depths[row] = rows.get(row).depth;
        }
        ProjectionLevels levels = ProjectionLevels.of(depths, rows.size());
        int width = frame.layer().width;
        int height = frame.layer().height;
        GpuBufferSlice previousProjection = RenderSystem.getProjectionMatrixBuffer();
        GpuBufferSlice previousFog = RenderSystem.getShaderFog();
        ProjectionType projectionType = RenderSystem.getProjectionType();
        try {
            frame.stats().phase(FramePhase.UNIFORM_PACK);
            assignSkyLayers(rows, levels, width, height, frame.colorFormat());
            int draws = drawCount(rows);
            int slots = LightmapAtlas.slots(rows.size());
            FrameTable.Layout layout = FrameTable.layout(rows.size() * ProjectionTable.ROW_TEXELS, rows.size() * ProjectionCameraTable.ROW_TEXELS,
                draws * ProjectionDrawTable.TEXELS_PER_DRAW, slots * LIGHTMAP_TEXELS, rows.size() * ProjectionCullTable.ROW_TEXELS,
                draws * ProjectionDrawTable.BOUNDS_TEXELS_PER_DRAW);
            FloatBuffer table = tables.frame.stage(layout);
            table.position(layout.projections() * ProjectionTable.FLOATS_PER_TEXEL);
            ProjectionTablePacker.pack(frame.tableRows(), table);
            table.clear();
            writeCameras(rows, slice(table, layout.cameras()));
            FloatBuffer culls = slice(table, layout.culls());
            for (int row = 0; row < rows.size(); row++) {
                ProjectionCullTable.write(culls, row, rows.get(row).cullPlanes);
            }
            uploadDraws(rows, draws, slice(table, layout.draws()), slice(table, layout.bounds()));
            boolean lightmapsChanged = writeLightmaps(rows, slots, slice(table, layout.lightmaps()));
            lightmapsChanged |= tables.frame.changed(layout.lightmaps(), slots * LIGHTMAP_TEXELS);
            tables.frame.upload();
            frame.stats().uploads(tables.takeUploads(), tables.takeUploadedBytes());
            frame.stats().endPhase(FramePhase.UNIFORM_PACK);
            frame.stats().phase(FramePhase.PASS_ENCODE);
            if (lightmapsChanged) {
                renderLightmaps(frame, rows.size());
            }
            for (int level = 0; level < levels.count(); level++) {
                owner(level, width, height);
            }
            renderSkies(frame, rows, levels, projectionType);
            renderOwners(frame, 0, levels, rows);
            for (int level = 0; level < levels.count(); level++) {
                boolean last = level == levels.count() - 1;
                boolean together = last && !levelFeatures(rows, levels, level);
                TextureTarget target = frame.targets().scratch(level, width, height);
                try (RenderPass pass = PortalPasses.open(() -> "Wormholes merged level", target.getColorTextureView(), Optional.empty(),
                    target.getDepthTextureView(), OptionalDouble.of(0.0))) {
                    fill(pass, frame, level, rows, levels);
                    drawLayer(pass, frame, ChunkSectionLayer.SOLID, level);
                    drawLayer(pass, frame, ChunkSectionLayer.CUTOUT, level);
                    if (together) {
                        drawLayer(pass, frame, ChunkSectionLayer.TRANSLUCENT, level);
                    }
                }
                renderFeatures(frame, rows, levels, level, true, projectionType);
                if (!last) {
                    renderOwners(frame, level + 1, levels, rows);
                }
                if (together) {
                    renderFeatures(frame, rows, levels, level, false, projectionType);
                }
            }
            for (int level = levels.count() - 1; level >= 0; level--) {
                boolean last = level == levels.count() - 1;
                if (last && !levelFeatures(rows, levels, level)) {
                    continue;
                }
                TextureTarget target = frame.targets().scratch(level, width, height);
                try (RenderPass pass = PortalPasses.open(() -> "Wormholes merged level translucent", target.getColorTextureView(), Optional.empty(),
                    target.getDepthTextureView(), OptionalDouble.empty())) {
                    if (!last) {
                        compositeChildren(pass, frame, level, rows, levels, width, height);
                    }
                    drawLayer(pass, frame, ChunkSectionLayer.TRANSLUCENT, level);
                }
                renderFeatures(frame, rows, levels, level, false, projectionType);
            }
            compositeRoots(frame, rows, levels, width, height);
            frame.stats().endPhase(FramePhase.PASS_ENCODE);
        } finally {
            RenderSystem.setProjectionMatrix(previousProjection, projectionType);
            RenderSystem.setShaderFog(previousFog);
            for (MergedProjection projection : rows) {
                if (projection.features != null) {
                    projection.features.closeFrame();
                }
            }
        }
    }

    void endFrame() {
        for (PortalFeatureRenderer renderer : features) {
            renderer.endFrame();
        }
    }

    @Override
    public void close() {
        tables.close();
        terrain.close();
        rectApertures.close();
        shapedApertures.close();
        for (PortalFeatureRenderer renderer : features) {
            renderer.close();
        }
        features.clear();
        for (OwnerTarget target : owners) {
            target.close();
        }
        owners.clear();
        for (TextureTarget target : skyLayers) {
            target.destroyBuffers();
        }
        skyLayers.clear();
        closeKeptDepth();
        closeLightmapAtlas();
        if (emptyIndices != null) {
            emptyIndices.close();
            emptyIndices = null;
        }
        if (pipelines != null) {
            pipelines.close();
            pipelines = null;
        }
        MemoryUtil.memFree(drawConstant);
    }

    /**
     * Gives each projection with a sky the first sky layer of its depth whose viewports its own does not overlap. Layer
     * 0 is the depth's own target, drawn in place; a projection whose viewport overlaps one already there draws its sky
     * into a further layer of the screen's size that the fill copies from.
     */
    private void assignSkyLayers(List<MergedProjection> rows, ProjectionLevels levels, int width, int height, GpuFormat colorFormat) {
        int layersNeeded = 0;
        for (int level = 0; level < levels.count(); level++) {
            List<List<PortalViewport>> layers = new ArrayList<>();
            for (int row = levels.start(level); row < levels.end(level); row++) {
                MergedProjection projection = rows.get(row);
                projection.skyLayer = -1;
                if (!projection.sky()) {
                    continue;
                }
                int chosen = 0;
                while (chosen < layers.size() && overlaps(layers.get(chosen), projection.viewport)) {
                    chosen++;
                }
                if (chosen == layers.size()) {
                    layers.add(new ArrayList<>());
                }
                layers.get(chosen).add(projection.viewport);
                projection.skyLayer = chosen;
            }
            layersNeeded = Math.max(layersNeeded, layers.size() - 1);
        }
        while (skyLayers.size() < layersNeeded) {
            skyLayers.add(null);
        }
        for (int layer = 0; layer < layersNeeded; layer++) {
            TextureTarget target = skyLayers.get(layer);
            if (target == null || target.width != width || target.height != height || target.getColorTexture().getFormat() != colorFormat) {
                if (target != null) {
                    target.destroyBuffers();
                }
                skyLayers.set(layer, new TextureTarget("Wormholes merged sky " + (layer + 1), width, height, colorFormat, GpuFormat.D32_FLOAT));
            }
        }
    }

    private static boolean overlaps(List<PortalViewport> placed, PortalViewport viewport) {
        for (PortalViewport other : placed) {
            if (viewport.x() < other.x() + other.width() && other.x() < viewport.x() + viewport.width()
                && viewport.y() < other.y() + other.height() && other.y() < viewport.y() + viewport.height()) {
                return true;
            }
        }
        return false;
    }

    private static FloatBuffer slice(FloatBuffer table, int texel) {
        return table.slice(texel * ProjectionTable.FLOATS_PER_TEXEL, table.limit() - texel * ProjectionTable.FLOATS_PER_TEXEL);
    }

    private void writeCameras(List<MergedProjection> rows, FloatBuffer out) {
        for (int row = 0; row < rows.size(); row++) {
            MergedProjection projection = rows.get(row);
            ProjectionCameraTable.write(new ProjectionCameraTable.ProjectionCamera(matrix(projection.contentProjection), matrix(projection.contentView),
                matrix(projection.apertureProjection), matrix(projection.apertureView), Math.max(projection.skyLayer, 0), projection.skyLayer >= 0),
                out, row * ProjectionCameraTable.ROW_FLOATS);
        }
    }

    /** Sub-draws of the frame: every terrain section of every projection, each aperture, each feathered edge and each coating. */
    private static int drawCount(List<MergedProjection> rows) {
        int draws = 0;
        for (MergedProjection projection : rows) {
            draws += projection.translucent.size();
            for (MergedProjection.StableSection section : projection.stable) {
                draws += (section.solid() != null ? 1 : 0) + (section.cutout() != null ? 1 : 0);
            }
            if (projection.aperture != null) {
                draws += projection.shaped && projection.feather > 0.0f ? 2 : 1;
                draws += projection.coating.isNone(projection.mirror) ? 0 : 1;
            }
        }
        return draws;
    }

    /**
     * Lays out every sub-draw of the frame: terrain sub-draws by layer, depth, handedness and index buffer, in row and
     * section order inside each run, then the aperture draws by depth and shape in row order. Each sub-draw's row, mesh
     * offset and bounds go to the frame table and its indirect command names the sub-draw as its first instance. The
     * solid and cutout sub-draws of every row's cached list come first; while every row keeps the same lists, depth
     * and handedness and the arena keeps their placements, those commands stay as staged and only their offsets are
     * written again.
     */
    private void uploadDraws(List<MergedProjection> rows, int draws, FloatBuffer drawTable, FloatBuffer boundsTable) {
        List<PortalGpuMesh> terrainMeshes = new ArrayList<>();
        List<PortalGpuMesh> rectMeshes = new ArrayList<>();
        List<PortalGpuMesh> shapedMeshes = new ArrayList<>();
        for (MergedProjection projection : rows) {
            for (MergedProjection.StableSection section : projection.stable) {
                if (section.solid() != null) {
                    terrainMeshes.add(section.solid());
                }
                if (section.cutout() != null) {
                    terrainMeshes.add(section.cutout());
                }
            }
            for (MergedProjection.SectionDraw section : projection.translucent) {
                terrainMeshes.add(section.mesh());
            }
            if (projection.aperture != null) {
                (projection.shaped ? shapedMeshes : rectMeshes).add(projection.aperture);
            }
        }
        terrain.require(terrainMeshes);
        rectApertures.require(rectMeshes);
        shapedApertures.require(shapedMeshes);
        if (!pipelines.instanced()) {
            requireTexels(terrain.vertexBuffer(), Integer.BYTES);
            requireTexels(rectApertures.vertexBuffer(), Integer.BYTES);
            requireTexels(shapedApertures.vertexBuffer(), Integer.BYTES);
        }
        ProjectionLevels levels = levelsOf(rows);
        MergedTables.Table table = pipelines.instanced() ? tables.commands : tables.pulls;
        boolean same = sameStable(rows);
        ByteBuffer commands = table.stage(pipelines.instanced() ? ProjectionDrawTable.commandBytes(draws) : ProjectionPullTable.bytes(draws), same);
        if (!same || !table.kept()) {
            layStable(rows, levels, commands);
        }
        runs.clear();
        runs.addAll(stableRuns);
        commandCount = stableDraws;
        for (int draw = 0; draw < stableDraws; draw++) {
            int row = stableDrawRows[draw];
            long key = stableDrawKeys[draw];
            Vec3 camera = rows.get(row).camera.pos;
            ProjectionDrawTable.write(drawTable, draw, row, (float) ((SectionPos.x(key) << 4) - camera.x), (float) ((SectionPos.y(key) << 4) - camera.y),
                (float) ((SectionPos.z(key) << 4) - camera.z));
            ProjectionDrawTable.writeBounds(boundsTable, draw, -1.0f, -1.0f, -1.0f, 17.0f, 17.0f, 17.0f);
        }
        for (int level = 0; level < levels.count(); level++) {
            for (boolean reflected : new boolean[] {false, true}) {
                Run run = null;
                for (int row = levels.start(level); row < levels.end(level); row++) {
                    MergedProjection projection = rows.get(row);
                    if (projection.reflected != reflected) {
                        continue;
                    }
                    for (MergedProjection.SectionDraw section : projection.translucent) {
                        MergedMeshArena.Placement placement = terrain.placement(section.mesh());
                        GpuBuffer indices = terrain.indexBuffer(placement);
                        if (run == null || run.indices != indices) {
                            run = new Run(RunKind.TERRAIN, ChunkSectionLayer.TRANSLUCENT, level, reflected, false, terrain, indices, placement,
                                commandCount);
                            runs.add(run);
                        }
                        ProjectionDrawTable.write(drawTable, commandCount, row, section.x(), section.y(), section.z());
                        ProjectionDrawTable.writeBounds(boundsTable, commandCount, -1.0f, -1.0f, -1.0f, 17.0f, 17.0f, 17.0f);
                        command(commands, run, placement, commandCount);
                    }
                }
            }
        }
        for (int level = 0; level < levels.count(); level++) {
            Run run = null;
            for (int row = levels.start(level); row < levels.end(level); row++) {
                MergedProjection projection = rows.get(row);
                if (projection.aperture == null) {
                    continue;
                }
                MergedMeshArena arena = projection.shaped ? shapedApertures : rectApertures;
                MergedMeshArena.Placement placement = arena.placement(projection.aperture);
                GpuBuffer indices = arena.indexBuffer(placement);
                if (run == null || run.shaped != projection.shaped || run.indices != indices) {
                    run = new Run(RunKind.APERTURE, null, level, false, projection.shaped, arena, indices, placement, commandCount);
                    runs.add(run);
                }
                command(commands, run, placement, row);
            }
            run = null;
            for (int row = levels.start(level); row < levels.end(level); row++) {
                MergedProjection projection = rows.get(row);
                if (projection.aperture == null || !projection.shaped || projection.feather <= 0.0f) {
                    continue;
                }
                MergedMeshArena.Placement placement = shapedApertures.placement(projection.aperture);
                if (run == null || run.indices != shapedApertures.indexBuffer(placement)) {
                    run = new Run(RunKind.FEATHER, null, level, false, true, shapedApertures, shapedApertures.indexBuffer(placement), placement,
                        commandCount);
                    runs.add(run);
                }
                command(commands, run, placement, row);
            }
            for (int row = levels.start(level); row < levels.end(level); row++) {
                MergedProjection projection = rows.get(row);
                if (projection.aperture == null || projection.coating.isNone(projection.mirror)) {
                    continue;
                }
                MergedMeshArena arena = projection.shaped ? shapedApertures : rectApertures;
                MergedMeshArena.Placement placement = arena.placement(projection.aperture);
                Run coated = new Run(RunKind.COATING, null, level, false, projection.shaped, arena, arena.indexBuffer(placement), placement,
                    commandCount);
                coated.coating = projection.coating;
                coated.mirror = projection.mirror;
                runs.add(coated);
                command(commands, coated, placement, row);
            }
        }
        table.upload();
    }

    /** Whether every row draws the same cached lists at the same depth and handedness as when the stable commands were laid. */
    private boolean sameStable(List<MergedProjection> rows) {
        if (stableEpoch != terrain.epoch() || stableInstanced != pipelines.instanced() || stableSources.size() != rows.size()) {
            return false;
        }
        for (int row = 0; row < rows.size(); row++) {
            MergedProjection projection = rows.get(row);
            if (stableSources.get(row) != projection.stableSource || stableVersions[row] != projection.stableVersion
                || stableDepths[row] != projection.depth || stableReflected[row] != projection.reflected) {
                return false;
            }
        }
        return true;
    }

    /**
     * Writes the solid and cutout commands of every row's cached list at the start of {@code commands}, by layer, depth,
     * handedness and index buffer, and remembers each sub-draw's row and section and what the layout depended on.
     */
    private void layStable(List<MergedProjection> rows, ProjectionLevels levels, ByteBuffer commands) {
        stableRuns.clear();
        commandCount = 0;
        int total = 0;
        for (MergedProjection projection : rows) {
            total += 2 * projection.stable.size();
        }
        if (stableDrawRows.length < total) {
            stableDrawRows = new int[total];
            stableDrawKeys = new long[total];
        }
        for (ChunkSectionLayer layer : List.of(ChunkSectionLayer.SOLID, ChunkSectionLayer.CUTOUT)) {
            for (int level = 0; level < levels.count(); level++) {
                for (boolean reflected : new boolean[] {false, true}) {
                    Run run = null;
                    for (int row = levels.start(level); row < levels.end(level); row++) {
                        MergedProjection projection = rows.get(row);
                        if (projection.reflected != reflected) {
                            continue;
                        }
                        for (MergedProjection.StableSection section : projection.stable) {
                            PortalGpuMesh mesh = section.mesh(layer);
                            if (mesh == null) {
                                continue;
                            }
                            MergedMeshArena.Placement placement = terrain.placement(mesh);
                            GpuBuffer indices = terrain.indexBuffer(placement);
                            if (run == null || run.indices != indices) {
                                run = new Run(RunKind.TERRAIN, layer, level, reflected, false, terrain, indices, placement, commandCount);
                                stableRuns.add(run);
                            }
                            stableDrawRows[commandCount] = row;
                            stableDrawKeys[commandCount] = section.key();
                            command(commands, run, placement, commandCount);
                        }
                    }
                }
            }
        }
        stableDraws = commandCount;
        stableEpoch = terrain.epoch();
        stableInstanced = pipelines.instanced();
        stableSources.clear();
        if (stableVersions.length < rows.size()) {
            stableVersions = new long[rows.size()];
            stableDepths = new int[rows.size()];
            stableReflected = new boolean[rows.size()];
        }
        for (int row = 0; row < rows.size(); row++) {
            MergedProjection projection = rows.get(row);
            stableSources.add(projection.stableSource);
            stableVersions[row] = projection.stableVersion;
            stableDepths[row] = projection.depth;
            stableReflected[row] = projection.reflected;
        }
    }

    /**
     * Appends one sub-draw of {@code placement} to {@code run}: an indirect command naming {@code instance} as its first
     * instance, or the pull entry that gives its vertices the same.
     */
    private void command(ByteBuffer out, Run run, MergedMeshArena.Placement placement, int instance) {
        int firstIndex = placement.quad() ? 0 : placement.firstIndex();
        if (pipelines.instanced()) {
            ProjectionDrawTable.command(out, commandCount, placement.indexCount(), firstIndex, placement.baseVertex(), instance);
        } else {
            ProjectionPullTable.write(out, commandCount, run.vertices, placement.baseVertex(), firstIndex, instance);
        }
        run.vertices = Math.addExact(run.vertices, placement.indexCount());
        run.count++;
        commandCount++;
    }

    /** Pulled vertices read an arena as texels of {@code bytes}; past what the device addresses the frame cannot draw here. */
    private static void requireTexels(GpuBuffer buffer, int bytes) {
        if (buffer != null && buffer.size() / bytes > ProjectionTableBuffer.deviceMaxTexelBufferElements()) {
            throw new IllegalStateException("Merged meshes exceed the device's texel buffer size");
        }
    }

    private static ProjectionLevels levelsOf(List<MergedProjection> rows) {
        int[] depths = new int[rows.size()];
        for (int row = 0; row < rows.size(); row++) {
            depths[row] = rows.get(row).depth;
        }
        return ProjectionLevels.of(depths, rows.size());
    }

    /** Stages every projection's lightmap parameters; true when the atlas has to be drawn again. */
    private boolean writeLightmaps(List<MergedProjection> rows, int slots, FloatBuffer out) {
        boolean created = lightmapAtlas == null || slots != lightmapSlots;
        if (created) {
            closeLightmapAtlas();
            lightmapSlots = slots;
            lightmapAtlas = RenderSystem.getDevice().createTexture("Wormholes merged lightmaps",
                GpuTexture.USAGE_RENDER_ATTACHMENT | GpuTexture.USAGE_TEXTURE_BINDING, GpuFormat.RGBA8_UNORM, LightmapAtlas.width(slots),
                LightmapAtlas.SLOT_TEXELS, 1, 1);
            lightmapAtlasView = RenderSystem.getDevice().createTextureView(lightmapAtlas);
        }
        for (int row = 0; row < rows.size(); row++) {
            LightmapRenderState light = rows.get(row).light;
            int at = row * LIGHTMAP_TEXELS * 4;
            out.put(at, light.skyFactor).put(at + 1, light.blockFactor).put(at + 2, light.nightVisionEffectIntensity).put(at + 3, light.darknessEffectScale);
            out.put(at + 4, light.bossOverlayWorldDarkening).put(at + 5, light.brightness);
            vector(out, at + 8, light.blockLightTint);
            vector(out, at + 12, light.skyLightColor);
            vector(out, at + 16, light.ambientColor);
            vector(out, at + 20, light.nightVisionColor);
        }
        return created;
    }

    private static void vector(FloatBuffer out, int at, Vector3fc value) {
        out.put(at, value.x()).put(at + 1, value.y()).put(at + 2, value.z());
    }

    private void renderLightmaps(Frame frame, int rows) {
        if (rows == 0) {
            return;
        }
        try (RenderPass pass = PortalPasses.open(() -> "Wormholes merged lightmaps", lightmapAtlasView, Optional.empty(), null, OptionalDouble.empty())) {
            pass.setPipeline(pipelines.lightmap(pass));
            bindTables(pass);
            drawScreen(pass, frame);
        }
    }

    private void renderSkies(Frame frame, List<MergedProjection> rows, ProjectionLevels levels, ProjectionType projectionType) {
        for (int level = 0; level < levels.count(); level++) {
            boolean projectionSet = false;
            for (int row = levels.start(level); row < levels.end(level); row++) {
                MergedProjection projection = rows.get(row);
                if (projection.skyLayer < 0) {
                    continue;
                }
                if (!projectionSet) {
                    RenderSystem.setProjectionMatrix(frame.targets().projection(level).getBuffer(frame.frameProjection()), projectionType);
                    projectionSet = true;
                }
                TextureTarget target = projection.skyLayer == 0 ? frame.targets().scratch(level, frame.layer().width, frame.layer().height)
                    : skyLayers.get(projection.skyLayer - 1);
                PortalViewport viewport = projection.viewport;
                projection.environment.prepareSky(frame.targets().sky(level));
                try (RenderPass pass = PortalPasses.open(() -> "Wormholes merged sky", target.getColorTextureView(), Optional.of(projection.fogColor),
                    target.getDepthTextureView(), OptionalDouble.of(0.0),
                    new RenderPass.RenderArea(viewport.x(), viewport.y(), viewport.width(), viewport.height()))) {
                    frame.stats().skyPass();
                    projection.environment.drawSky(frame.targets().sky(level), pass);
                }
            }
        }
    }

    private void owner(int level, int width, int height) {
        while (owners.size() <= level) {
            owners.add(new OwnerTarget());
        }
        owners.get(level).resize(width, height);
    }

    /**
     * Records which projection of {@code level} owns each pixel. Level 0 draws the root apertures into the portal layer's
     * depth, as the per-projection composites into the layer do; a deeper level draws its apertures into the parent
     * level's depth, kept to pixels their parent owns, as a child composite into its parent's view does.
     */
    private void renderOwners(Frame frame, int level, ProjectionLevels levels, List<MergedProjection> rows) {
        GpuTextureView depth = level == 0 ? frame.layer().getDepthTextureView()
            : frame.targets().scratch(level - 1, frame.layer().width, frame.layer().height).getDepthTextureView();
        try (RenderPass pass = PortalPasses.open(() -> "Wormholes merged owners", owners.get(level).view, Optional.of(new Vector4f(0.0f)),
            depth, level == 0 ? OptionalDouble.of(0.0) : OptionalDouble.empty())) {
            for (Run run : runs) {
                if (run.kind != RunKind.APERTURE || run.level != level) {
                    continue;
                }
                pass.setPipeline(pipelines.owner(run.shaped, level > 0, pass));
                bindTables(pass);
                if (level > 0) {
                    pass.setUniform("ParentOwner", owners.get(level - 1).view, nearest());
                }
                MergedMeshArena arena = run.shaped ? shapedApertures : rectApertures;
                pass.setVertexBuffer(0, arena.vertexBuffer().slice());
                pass.setIndexBuffer(run.indices, run.indexType);
                drawRun(pass, run);
            }
        }
    }

    /** Fills the pixels each projection of the level owns with its sky, or its fog colour when it has none. */
    private void fill(RenderPass pass, Frame frame, int level, List<MergedProjection> rows, ProjectionLevels levels) {
        int layers = 0;
        for (int row = levels.start(level); row < levels.end(level); row++) {
            layers = Math.max(layers, rows.get(row).skyLayer);
        }
        pass.setPipeline(pipelines.fill(pass));
        for (int layer = 0; layer <= layers; layer++) {
            bindTables(pass);
            pass.setUniform("Owner", owners.get(level).view, nearest());
            pass.setUniform("SkyLayer", layer == 0 ? lightmapAtlasView : skyLayers.get(layer - 1).getColorTextureView(), nearest());
            pushConstant(pass, layer);
            drawScreen(pass, frame);
        }
    }

    private void bindTables(RenderPass pass) {
        pass.setUniform(MergedTables.FRAME, tables.frame.view(), nearest());
    }

    private void drawLayer(RenderPass pass, Frame frame, ChunkSectionLayer layer, int level) {
        for (Run run : runs) {
            if (run.kind != RunKind.TERRAIN || run.layer != layer || run.level != level || run.count == 0) {
                continue;
            }
            pass.setPipeline(pipelines.terrain(layer, run.reflected, frame.rgss(), pass));
            bindTables(pass);
            pass.setUniform("Sampler0", frame.blockAtlas(), frame.terrainSampler());
            pass.setUniform("LightmapAtlas", lightmapAtlasView, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
            pass.setUniform("Owner", owners.get(level).view, nearest());
            pass.setVertexBuffer(0, terrain.vertexBuffer().slice());
            pass.setIndexBuffer(run.indices, run.indexType);
            drawRun(pass, run);
        }
    }

    /**
     * One run of sub-draws as one draw: an indirect multi-draw, or without instanced draws a draw of every index of the
     * run whose vertices pull their sub-draw, mesh vertex and attributes.
     */
    private void drawRun(RenderPass pass, Run run) {
        if (pipelines.instanced()) {
            pass.drawIndexedIndirect(tables.commands.slice((long) run.first * ProjectionDrawTable.COMMAND_BYTES,
                (long) run.count * ProjectionDrawTable.COMMAND_BYTES), run.count);
            return;
        }
        pass.setUniform(MergedTables.PULLS, tables.pulls.buffer());
        pass.setUniform(MergedTables.SHORT_INDICES, indices(run.arena.shortIndexBuffer()));
        pass.setUniform(MergedTables.INT_INDICES, indices(run.arena.intIndexBuffer()));
        pass.setUniform(MergedTables.VERTICES, run.arena.vertexBuffer());
        if (run.kind == RunKind.TERRAIN) {
            pass.setUniform(MergedTables.COLORS, run.arena.vertexBuffer());
        }
        pushConstant(pass, run.first, run.count, run.source);
        pass.draw(run.vertices, 1, 0, 0);
    }

    /** An index arena to bind, or a small empty one while the arena has none. */
    private GpuBuffer indices(GpuBuffer arena) {
        if (arena != null) {
            return arena;
        }
        if (emptyIndices == null) {
            emptyIndices = RenderSystem.getDevice().createBuffer(() -> "Merged empty indices", GpuBuffer.USAGE_UNIFORM_TEXEL_BUFFER, 16L);
        }
        return emptyIndices;
    }

    private void renderFeatures(Frame frame, List<MergedProjection> rows, ProjectionLevels levels, int level, boolean solid,
                                ProjectionType projectionType) {
        TextureTarget target = null;
        for (int row = levels.start(level); row < levels.end(level); row++) {
            MergedProjection projection = rows.get(row);
            boolean drawsFeatures = projection.features != null && projection.features.prepared();
            if (!drawsFeatures && (solid || !projection.environment.clouds())) {
                continue;
            }
            if (target == null) {
                target = frame.targets().scratch(level, frame.layer().width, frame.layer().height);
            }
            RenderSystem.setProjectionMatrix(frame.targets().projection(level).getBuffer(projection.contentProjection), projectionType);
            RenderSystem.setShaderFog(projection.environment.fogBuffer());
            PipelineCache featurePipelines = frame.portalPipelines().features(projection.reflected);
            PipelineCache previousPipelines = featurePipelines == null ? null : RenderSystem.setCurrentPipelineCache(featurePipelines);
            PortalViewport viewport = projection.viewport;
            boolean crowded = crowded(rows, levels, level, row);
            if (crowded) {
                keepDepth(target);
            }
            try (PortalLightmapScope lightmap = drawsFeatures ? new PortalLightmapScope(projection.environment.lightmap()) : null;
                 RenderPass pass = PortalPasses.open(() -> "Wormholes merged features", target.getColorTextureView(), Optional.empty(),
                     target.getDepthTextureView(), OptionalDouble.empty(),
                     new RenderPass.RenderArea(viewport.x(), viewport.y(), viewport.width(), viewport.height()))) {
                frame.stats().featurePass();
                if (crowded) {
                    confine(pass, frame, level, row, false);
                }
                if (solid) {
                    projection.features.executeSolid(pass);
                } else {
                    if (drawsFeatures) {
                        projection.features.executeTranslucent(pass);
                    }
                    projection.environment.renderClouds(pass);
                }
                if (crowded) {
                    confine(pass, frame, level, row, true);
                }
            } finally {
                if (featurePipelines != null) {
                    RenderSystem.setCurrentPipelineCache(previousPipelines);
                }
            }
        }
    }

    /** Whether another projection of the level shares part of this row's viewport, so its features could draw over that one's pixels. */
    private static boolean crowded(List<MergedProjection> rows, ProjectionLevels levels, int level, int row) {
        PortalViewport viewport = rows.get(row).viewport;
        for (int other = levels.start(level); other < levels.end(level); other++) {
            if (other != row && overlaps(List.of(rows.get(other).viewport), viewport)) {
                return true;
            }
        }
        return false;
    }

    /** Copies the level's depth so the pixels a crowded row's features must not touch can get it back. */
    private void keepDepth(TextureTarget target) {
        GpuTexture depth = target.getDepthTexture();
        if (keptDepth == null || keptDepth.getWidth(0) != depth.getWidth(0) || keptDepth.getHeight(0) != depth.getHeight(0)
            || keptDepth.getFormat() != depth.getFormat()) {
            closeKeptDepth();
            keptDepth = RenderSystem.getDevice().createTexture("Wormholes merged kept depth",
                GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING, depth.getFormat(), depth.getWidth(0), depth.getHeight(0), 1, 1);
            keptDepthView = RenderSystem.getDevice().createTextureView(keptDepth);
        }
        RenderSystem.getDevice().createCommandEncoder().copyTextureToTexture(depth, keptDepth, 0, 0, 0, 0, 0, depth.getWidth(0), depth.getHeight(0));
    }

    /** Closes every pixel of the level but {@code row}'s to features, or with {@code restore} gives them their kept depth back. */
    private void confine(RenderPass pass, Frame frame, int level, int row, boolean restore) {
        pass.setPipeline(pipelines.confine(restore, pass));
        pass.setUniform("Owner", owners.get(level).view, nearest());
        if (restore) {
            pass.setUniform("Kept", keptDepthView, nearest());
        }
        pushConstant(pass, row);
        drawScreen(pass, frame);
    }

    private void closeKeptDepth() {
        if (keptDepthView != null) {
            keptDepthView.close();
            keptDepthView = null;
        }
        if (keptDepth != null) {
            keptDepth.close();
            keptDepth = null;
        }
    }

    private static boolean levelFeatures(List<MergedProjection> rows, ProjectionLevels levels, int level) {
        for (int row = levels.start(level); row < levels.end(level); row++) {
            if (rows.get(row).features()) {
                return true;
            }
        }
        return false;
    }

    /** Copies the next level's owned pixels into this level and draws their edge feathers, as the child composites do. */
    private void compositeChildren(RenderPass pass, Frame frame, int level, List<MergedProjection> rows, ProjectionLevels levels, int width, int height) {
        pass.setPipeline(pipelines.child(pass));
        pass.setUniform("Owner", owners.get(level + 1).view, nearest());
        pass.setUniform("LevelColor", frame.targets().scratch(level + 1, width, height).getColorTextureView(), nearest());
        drawScreen(pass, frame);
        drawCoatings(pass, level + 1, owners.get(level).view);
        for (Run run : runs) {
            if (run.kind != RunKind.FEATHER || run.level != level + 1) {
                continue;
            }
            pass.setPipeline(pipelines.feather(false, pass));
            bindTables(pass);
            pass.setUniform("Owner", owners.get(level).view, nearest());
            pass.setVertexBuffer(0, shapedApertures.vertexBuffer().slice());
            pass.setIndexBuffer(run.indices, run.indexType);
            drawRun(pass, run);
        }
    }

    private void compositeRoots(Frame frame, List<MergedProjection> rows, ProjectionLevels levels, int width, int height) {
        TextureTarget level = frame.targets().scratch(0, width, height);
        try (RenderPass pass = PortalPasses.open(() -> "Wormholes merged composite", frame.layer().getColorTextureView(), Optional.of(new Vector4f(0.0f)),
            frame.viewDepth().getDepthTextureView(), OptionalDouble.of(0.0))) {
            pass.setPipeline(pipelines.root(pass));
            bindTables(pass);
            pass.setUniform("Owner", owners.getFirst().view, nearest());
            pass.setUniform("LevelColor", level.getColorTextureView(), nearest());
            pass.setUniform("LevelDepth", level.getDepthTextureView(), nearest());
            drawScreen(pass, frame);
            drawCoatings(pass, 0, frame.layer().getDepthTextureView());
            for (Run run : runs) {
                if (run.kind != RunKind.FEATHER || run.level != 0) {
                    continue;
                }
                pass.setPipeline(pipelines.feather(true, pass));
                bindTables(pass);
                pass.setUniform("LayerDepth", frame.layer().getDepthTextureView(), nearest());
                pass.setVertexBuffer(0, shapedApertures.vertexBuffer().slice());
                pass.setIndexBuffer(run.indices, run.indexType);
                drawRun(pass, run);
            }
        }
    }

    /**
     * Draws the coating of every coated aperture of {@code level} over the view it now shows, before the edge feathers. A
     * root tests against the layer depth the owner pass wrote, a nested one against its parent level's owners in
     * {@code test}.
     */
    private void drawCoatings(RenderPass pass, int level, GpuTextureView test) {
        for (Run run : runs) {
            if (run.kind != RunKind.COATING || run.level != level) {
                continue;
            }
            pass.setPipeline(pipelines.coating(run.shaped, level == 0, pass));
            bindTables(pass);
            pass.setUniform(level == 0 ? "LayerDepth" : "Owner", test, nearest());
            pass.setUniform("Coating", CoatingUniforms.buffer(run.coating, run.mirror));
            pass.setVertexBuffer(0, run.arena.vertexBuffer().slice());
            pass.setIndexBuffer(run.indices, run.indexType);
            drawRun(pass, run);
        }
    }

    private static void drawScreen(RenderPass pass, Frame frame) {
        frame.screen().draw(pass);
    }

    private void pushConstant(RenderPass pass, int value) {
        pushConstant(pass, value, 0, 0);
    }

    private void pushConstant(RenderPass pass, int x, int y, int z) {
        drawConstant.clear();
        drawConstant.putInt(0, x).putInt(4, y).putInt(8, z).putInt(12, 0);
        drawConstant.limit(MergedPipelines.DRAW_CONSTANT_BYTES);
        pass.pushConstants(drawConstant);
    }

    private static GpuSampler nearest() {
        return RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
    }

    private static ProjectionMatrix matrix(Matrix4f matrix) {
        return ProjectionMatrix.of(matrix.get(new float[ProjectionMatrix.FLOATS]));
    }

    private void closeLightmapAtlas() {
        if (lightmapAtlasView != null) {
            lightmapAtlasView.close();
            lightmapAtlasView = null;
        }
        if (lightmapAtlas != null) {
            lightmapAtlas.close();
            lightmapAtlas = null;
        }
        lightmapSlots = 0;
    }

    private enum RunKind {
        TERRAIN,
        APERTURE,
        FEATHER,
        /** One coated aperture per run, so each run binds its own coating. */
        COATING
    }

    /** Consecutive sub-draws that share a pipeline and an index buffer. */
    private static final class Run {
        private final RunKind kind;
        private final ChunkSectionLayer layer;
        private final int level;
        private final boolean reflected;
        private final boolean shaped;
        private final MergedMeshArena arena;
        private final GpuBuffer indices;
        private final IndexType indexType;
        private final int source;
        private final int first;
        private int count;
        private int vertices;
        private ApertureCoating coating;
        private boolean mirror;

        private Run(RunKind kind, ChunkSectionLayer layer, int level, boolean reflected, boolean shaped, MergedMeshArena arena, GpuBuffer indices,
                    MergedMeshArena.Placement placement, int first) {
            this.kind = kind;
            this.layer = layer;
            this.level = level;
            this.reflected = reflected;
            this.shaped = shaped;
            this.arena = arena;
            this.indices = indices;
            this.indexType = placement.indexType();
            this.source = placement.quad() ? ProjectionPullTable.QUADS
                : placement.indexType() == IndexType.SHORT ? ProjectionPullTable.SHORT_INDICES : ProjectionPullTable.INT_INDICES;
            this.first = first;
        }
    }

    /** A screen-size owner texture: the row plus one of the projection that owns each pixel, 0 where none does. */
    private static final class OwnerTarget implements AutoCloseable {
        private GpuTexture texture;
        private GpuTextureView view;

        private void resize(int width, int height) {
            if (texture != null && texture.getWidth(0) == width && texture.getHeight(0) == height) {
                return;
            }
            close();
            texture = RenderSystem.getDevice().createTexture("Wormholes merged owners",
                GpuTexture.USAGE_RENDER_ATTACHMENT | GpuTexture.USAGE_TEXTURE_BINDING, MergedPipelines.OWNER_FORMAT, width, height, 1, 1);
            view = RenderSystem.getDevice().createTextureView(texture);
        }

        @Override
        public void close() {
            if (view != null) {
                view.close();
                view = null;
            }
            if (texture != null) {
                texture.close();
                texture = null;
            }
        }
    }

    /**
     * One merged frame: its rows in row order, the projection table, the targets and the state the per-projection draws
     * would have read.
     */
    record Frame(List<MergedProjection> rows, List<ProjectionRow> tableRows, PortalRenderTargets targets, PortalPipelines portalPipelines,
                 TextureTarget layer, TextureTarget viewDepth, GpuFormat colorFormat, Matrix4f frameProjection, boolean rgss,
                 GpuTextureView blockAtlas, GpuSampler terrainSampler, PortalGpuMesh screen, PortalFrameStats stats) {
    }
}
