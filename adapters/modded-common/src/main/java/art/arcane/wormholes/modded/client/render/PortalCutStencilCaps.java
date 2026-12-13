package art.arcane.wormholes.modded.client.render;

import art.arcane.optics.math.Box;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.block.BlockStateModelSet;
import net.minecraft.client.renderer.block.FluidStateModelSet;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector4dc;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Cut caps for stencil views, which draw the destination with the game's own level renderer: the blocks the view's clip
 * plane passes through inside the aperture are copied from the destination level, capped on a worker and drawn in the
 * layer's terrain pass, solid and cutout caps after the solid terrain and translucent caps after the translucent
 * terrain, with the programs that draw the layer's terrain. A view's caps are built again only when its plane, the cells
 * around the cut or the materials those programs read change. Render thread only.
 */
public final class PortalCutStencilCaps {
    private static final PortalCutStencilCaps INSTANCE = new PortalCutStencilCaps();
    /** Cells read around the cut cells, enough for models that look at their neighbours' neighbours. */
    private static final int MARGIN = 2;
    private static final long IDLE_NANOS = 5_000_000_000L;

    private final Map<Object, View> views = new HashMap<>();
    private final ConcurrentLinkedQueue<Completion> completions = new ConcurrentLinkedQueue<>();
    private final ExecutorService compiler = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon()
        .priority(Thread.NORM_PRIORITY - 1).name("Wormholes portal cut mesher").factory());

    private PortalCutStencilCaps() {
    }

    public static PortalCutStencilCaps instance() {
        return INSTANCE;
    }

    /**
     * Draws the caps of one layer of a stencil view into {@code pass} with {@code shading}. {@code key} names the view at this depth,
     * {@code plane} is its clip plane in destination coordinates with the kept side positive and {@code aperture} the opening's box there.
     */
    public void draw(Object key, ClientLevel level, Vector4dc plane, Box aperture, Vec3 camera, Matrix4fc viewRotation, GpuSampler atlasSampler,
                     RenderPass pass, boolean translucent, PortalCutShading shading) {
        finishBuilds();
        View view = views.get(key);
        if (!translucent) {
            PortalTerrainMaterials materials = shading.materials();
            if (materials == null) {
                return;
            }
            PortalCut cut = new PortalCut(plane.x(), plane.y(), plane.z(), plane.w(), aperture.min(0), aperture.min(1), aperture.min(2),
                aperture.max(0), aperture.max(1), aperture.max(2));
            if (view == null || view.level != level || !view.materials.equals(materials)) {
                if (view != null) {
                    view.close();
                }
                view = new View(level, materials);
                views.put(key, view);
            }
            view.update(cut);
            view.used = System.nanoTime();
            dropIdle(view.used);
        }
        if (view == null || view.sections.isEmpty()) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        GpuTextureView atlas = PortalCutPipelines.atlas();
        GpuTextureView lightmap = minecraft.gameRenderer.lightmap();
        for (ChunkSectionLayer layer : ChunkSectionLayer.values()) {
            if ((layer == ChunkSectionLayer.TRANSLUCENT) != translucent || !view.draws(layer)) {
                continue;
            }
            CompiledRenderPipeline pipeline = shading.begin(layer, pass);
            try {
                if (pipeline == null) {
                    continue;
                }
                pass.setPipeline(pipeline);
                RenderSystem.bindDefaultUniforms(pass);
                pass.setUniform("Sampler0", atlas, atlasSampler);
                pass.setUniform("Sampler2", lightmap, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
                for (Section section : view.sections) {
                    PortalGpuMesh mesh = section.layers.get(layer);
                    if (mesh == null) {
                        continue;
                    }
                    Matrix4f transform = new Matrix4f(viewRotation).translate((float) ((SectionPos.x(section.key) << 4) - camera.x),
                        (float) ((SectionPos.y(section.key) << 4) - camera.y), (float) ((SectionPos.z(section.key) << 4) - camera.z));
                    pass.setUniform("DynamicTransforms", RenderSystem.getDynamicUniforms().writeTransform(transform));
                    mesh.draw(pass);
                    PortalCutStats.queued(1);
                }
            } finally {
                shading.end();
            }
        }
    }

    /** Only a cut with visible caps needs to suppress the removed geometry in the shadow pass. */
    public boolean hasCaps(Object key, ClientLevel level) {
        View view = views.get(key);
        return view != null && view.level == level && !view.sections.isEmpty();
    }

    public void clear() {
        for (View view : views.values()) {
            view.close();
        }
        views.clear();
    }

    private void dropIdle(long now) {
        for (Iterator<View> iterator = views.values().iterator(); iterator.hasNext();) {
            View view = iterator.next();
            if (now - view.used > IDLE_NANOS) {
                view.close();
                iterator.remove();
            }
        }
    }

    private void finishBuilds() {
        Completion completion;
        while ((completion = completions.poll()) != null) {
            View view = completion.view();
            List<PortalSectionMesh> meshes = completion.meshes();
            if (view.closed || view.generation != completion.generation()) {
                closeAll(meshes);
                continue;
            }
            view.building = false;
            if (completion.failure() != null) {
                closeAll(meshes);
                Throwable cause = completion.failure().getCause() == null ? completion.failure() : completion.failure().getCause();
                if (cause instanceof Error error) {
                    throw error;
                }
                throw new IllegalStateException("Unable to build the portal cut caps", cause);
            }
            view.replace(completion.keys(), meshes);
        }
    }

    private static void closeAll(List<PortalSectionMesh> meshes) {
        if (meshes != null) {
            for (PortalSectionMesh mesh : meshes) {
                mesh.close();
            }
        }
    }

    private record Completion(View view, int generation, LongArrayList keys, List<PortalSectionMesh> meshes, Throwable failure) {
    }

    private record Section(long key, EnumMap<ChunkSectionLayer, PortalGpuMesh> layers) {
    }

    private final class View {
        private final ClientLevel level;
        private final PortalTerrainMaterials materials;
        private final List<Section> sections = new ArrayList<>();
        private PortalCut cut;
        private long contents;
        private PortalCut builtCut;
        private long builtContents;
        private boolean building;
        private boolean closed;
        private int generation;
        private long used;

        private View(ClientLevel level, PortalTerrainMaterials materials) {
            this.level = level;
            this.materials = materials;
        }

        private boolean draws(ChunkSectionLayer layer) {
            for (Section section : sections) {
                if (section.layers.containsKey(layer)) {
                    return true;
                }
            }
            return false;
        }

        /** Starts a build when the plane or the cells around the cut differ from what the current caps were built from. */
        private void update(PortalCut next) {
            if (!next.equals(cut)) {
                cut = next;
                generation++;
                building = false;
            }
            int[] bounds = cellBounds(cut, level);
            contents = bounds == null ? 0L : contents(bounds);
            if (bounds == null) {
                if (!sections.isEmpty()) {
                    closeSections();
                }
                builtCut = cut;
                builtContents = contents;
                return;
            }
            if (building || cut.equals(builtCut) && contents == builtContents) {
                return;
            }
            PortalCutSnapshot snapshot = PortalCutSnapshot.capture(level, bounds[0] - MARGIN, bounds[1] - MARGIN, bounds[2] - MARGIN,
                bounds[3] + MARGIN, bounds[4] + MARGIN, bounds[5] + MARGIN);
            Minecraft minecraft = Minecraft.getInstance();
            BlockStateModelSet models = minecraft.getModelManager().getBlockStateModelSet();
            FluidStateModelSet fluids = minecraft.getModelManager().getFluidStateModelSet();
            boolean ambientOcclusion = minecraft.options.ambientOcclusion().get();
            boolean cutoutLeaves = minecraft.options.cutoutLeaves().get();
            PortalTerrainMaterials buildMaterials = materials;
            PortalCut target = cut;
            int buildGeneration = generation;
            LongArrayList keys = target.sections();
            building = true;
            builtCut = target;
            builtContents = contents;
            PortalCutStats.built();
            CompletableFuture.supplyAsync(() -> {
                    List<PortalSectionMesh> meshes = new ArrayList<>(keys.size());
                    try {
                        for (int index = 0; index < keys.size(); index++) {
                            meshes.add(PortalSectionMesh.compileCaps(keys.getLong(index), snapshot, models, fluids, minecraft.getBlockColors(),
                                ambientOcclusion, cutoutLeaves, buildMaterials, target));
                        }
                    } catch (RuntimeException | Error failure) {
                        closeAll(meshes);
                        throw failure;
                    }
                    return meshes;
                }, compiler)
                .whenComplete((meshes, failure) -> completions.add(new Completion(this, buildGeneration, keys, meshes, failure)));
        }

        private void replace(LongArrayList keys, List<PortalSectionMesh> meshes) {
            closeSections();
            for (int index = 0; index < meshes.size(); index++) {
                try (PortalSectionMesh mesh = meshes.get(index)) {
                    EnumMap<ChunkSectionLayer, PortalGpuMesh> layers = new EnumMap<>(ChunkSectionLayer.class);
                    mesh.meshes().forEach((layer, data) -> layers.put(layer, new PortalGpuMesh(data,
                        layer == ChunkSectionLayer.TRANSLUCENT ? mesh.translucentSort() : null)));
                    if (!layers.isEmpty()) {
                        sections.add(new Section(keys.getLong(index), layers));
                    }
                }
            }
        }

        private void closeSections() {
            for (Section section : sections) {
                for (PortalGpuMesh mesh : section.layers().values()) {
                    mesh.close();
                }
            }
            sections.clear();
        }

        private void close() {
            closed = true;
            closeSections();
        }

        /** A digest of the block states and light of the cut cells and their margin, and of the settings the models are built with. */
        private long contents(int[] bounds) {
            Minecraft minecraft = Minecraft.getInstance();
            long digest = System.identityHashCode(minecraft.getModelManager().getBlockStateModelSet());
            digest = digest * 31L + (minecraft.options.ambientOcclusion().get() ? 1L : 0L) + (minecraft.options.cutoutLeaves().get() ? 2L : 0L);
            BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
            for (int y = bounds[1] - MARGIN; y <= bounds[4] + MARGIN; y++) {
                for (int z = bounds[2] - MARGIN; z <= bounds[5] + MARGIN; z++) {
                    for (int x = bounds[0] - MARGIN; x <= bounds[3] + MARGIN; x++) {
                        cursor.set(x, y, z);
                        digest = digest * 31L + System.identityHashCode(level.getBlockState(cursor));
                        digest = digest * 31L + (level.getBrightness(LightLayer.BLOCK, cursor) << 4 | level.getBrightness(LightLayer.SKY, cursor));
                    }
                }
            }
            return digest;
        }
    }

    /** The box of the non-air cells the cut crosses, as min x, y, z and max x, y, z, or null when it crosses none. */
    private static int[] cellBounds(PortalCut cut, ClientLevel level) {
        Objects.requireNonNull(cut, "cut");
        int[] bounds = null;
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int y = (int) Math.floor(cut.minY()); y <= (int) Math.floor(cut.maxY()); y++) {
            for (int z = (int) Math.floor(cut.minZ()); z <= (int) Math.floor(cut.maxZ()); z++) {
                for (int x = (int) Math.floor(cut.minX()); x <= (int) Math.floor(cut.maxX()); x++) {
                    if (!cut.crosses(x, y, z, 1.0D, 1.0D, 1.0D) || level.getBlockState(cursor.set(x, y, z)).isAir()) {
                        continue;
                    }
                    if (bounds == null) {
                        bounds = new int[] {x, y, z, x, y, z};
                    } else {
                        bounds[0] = Math.min(bounds[0], x);
                        bounds[1] = Math.min(bounds[1], y);
                        bounds[2] = Math.min(bounds[2], z);
                        bounds[3] = Math.max(bounds[3], x);
                        bounds[4] = Math.max(bounds[4], y);
                        bounds[5] = Math.max(bounds[5], z);
                    }
                }
            }
        }
        return bounds;
    }
}
