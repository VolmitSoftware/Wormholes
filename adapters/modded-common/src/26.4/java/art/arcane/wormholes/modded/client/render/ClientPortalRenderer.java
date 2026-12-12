package art.arcane.wormholes.modded.client.render;

import art.arcane.optics.render.counters.FramePhase;
import art.arcane.optics.render.table.ProjectionCullTable;
import art.arcane.optics.render.table.ProjectionRow;
import art.arcane.optics.render.table.ProjectionTable;
import art.arcane.optics.render.counters.GpuSpan;
import art.arcane.wormholes.modded.client.ClientMeshWorld;
import art.arcane.wormholes.modded.client.ClientPortal;
import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.network.client.TravelMessage;
import art.arcane.wormholes.modded.client.WormholesClientConfig;
import art.arcane.wormholes.modded.client.render.iris.IrisMeshFrame;
import art.arcane.wormholes.modded.client.render.iris.IrisMeshCamera;
import art.arcane.wormholes.modded.client.render.iris.IrisViewPipelines;
import art.arcane.wormholes.modded.client.render.iris.IrisMeshMaterials;
import art.arcane.wormholes.modded.client.render.stencil.PortalBackends;
import art.arcane.wormholes.modded.client.render.stencil.PortalLayerMath;
import art.arcane.wormholes.modded.client.render.stencil.PortalStencilRenderer;
import art.arcane.wormholes.modded.client.render.stencil.PortalViews;
import art.arcane.wormholes.modded.client.render.stencil.PortalStencil;
import art.arcane.wormholes.modded.client.render.stencil.PortalSurface;
import art.arcane.wormholes.modded.client.render.stencil.PortalViewSelection;
import art.arcane.wormholes.modded.client.render.stencil.StencilPipelines;

import art.arcane.optics.aperture.ApertureCoverage;
import art.arcane.optics.aperture.AperturePolygon;
import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.optics.aperture.ApertureCoating;
import art.arcane.optics.stream.EnvironmentState;
import art.arcane.optics.stream.ViewStreamMessage;
import art.arcane.optics.frame.Frame;
import art.arcane.optics.frame.Similarity;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.shape.ShapeMesh;
import art.arcane.wormholes.portal.ApertureKind;
import art.arcane.wormholes.modded.client.ClientRenderAccess;
import com.mojang.blaze3d.ProjectionType;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.PipelineCache;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.logging.LogUtils;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.AddressMode;
import com.mojang.renderpearl.api.textures.FilterMode;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.TextureFilteringMethod;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.renderer.DynamicGpuData;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.BlockStateModelSet;
import net.minecraft.client.renderer.block.FluidStateModelSet;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.core.SectionPos;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.AABB;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Matrix4d;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector4d;
import org.joml.Quaternionf;
import org.joml.Vector4f;
import org.joml.Vector4fc;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.NavigableMap;
import java.util.LinkedHashMap;
import java.util.IdentityHashMap;
import java.util.TreeMap;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import java.util.function.BooleanSupplier;

public final class ClientPortalRenderer {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final BooleanSupplier CLIP_DEPTH = () -> ClientRenderAccess.zeroToOneDepth();
    private static final float WARM_NEAR = 0.05F;
    private static final long MAX_GPU_BYTES = 128L * 1024L * 1024L;
    static final long RETRY_NANOS = 5_000_000_000L;
    private static final long BUILD_DISPATCH_NANOS = 2_000_000L;
    /** An eye this close to a styled aperture sees it live, so walking through it never meets a held picture. */
    public static final double STYLE_LIVE_DISTANCE = 2.0D;
    private static final Vector4fc WHITE = new Vector4f(1.0f);
    private static final int VIEW_UNIFORM_BYTES = 64 + StreamedShading.FRAME_BYTES + StreamedShading.CLOUD_BYTES;
    private static final Matrix4fc IDENTITY_TEXTURE = new Matrix4f();
    private static final Comparator<Section> FARTHER_SECTION_FIRST = Comparator.comparingDouble((Section section) -> section.sortDistance).reversed();
    static final int MESH_WORKERS = Math.max(1, Math.min(Runtime.getRuntime().availableProcessors() - 2, 6));
    /** Completions are drained once a frame, so each worker keeps a second job queued behind the one it is meshing. */
    static final int BUILD_SLOTS = MESH_WORKERS * 2;
    private static final ClientPortalRenderer INSTANCE = new ClientPortalRenderer();
    private final Int2ObjectOpenHashMap<Portal> portals = new Int2ObjectOpenHashMap<>();
    private final ExecutorService compiler = Executors.newFixedThreadPool(MESH_WORKERS, Thread.ofPlatform().daemon()
        .priority(Thread.NORM_PRIORITY - 1).name("Wormholes portal mesher ", 1).factory());
    private final double[] candidateDistances = new double[BUILD_SLOTS];
    private final ConcurrentLinkedQueue<MeshCompletion> meshCompletions = new ConcurrentLinkedQueue<>();
    private final List<Portal> visible = new ArrayList<>();
    private final List<Portal> buildDemand = new ArrayList<>();
    private final List<Portal> shaded = new ArrayList<>();
    private BlockStateModelSet models;
    private PortalPipelines pipelines;
    private int frameWidth;
    private int frameHeight;
    private CameraRenderState camera;
    private CameraRenderState rootCamera;
    private ClientLevel frameLevel;
    private final PortalRenderTargets targets = new PortalRenderTargets();
    private final PortalDepthCopy depthCopy = new PortalDepthCopy();
    private final PortalFrameStats stats = PortalFrameStats.instance();
    private StreamedShading shading = StreamedShading.NONE;
    private boolean shadingActive;
    private TextureTarget portalLayer;
    private TextureTarget portalViewDepth;
    private PortalGpuMesh layerMesh;
    private final Matrix4f frameProjection = new Matrix4f();
    private int pendingBuilds;
    private int residentBuilds;
    private int lastBuildPortal;
    private long buildBudgetNanos = BUILD_DISPATCH_NANOS;
    private long retainedSequence;
    private long gpuBytes;
    private long preparedFrame;
    private long terrainFrames;
    private long terrainDraws;
    private long frameTerrainDraws;
    private long lastTerrainFrame;
    private long lastAffineRevision = -1L;
    private final LinkedHashMap<RetainedMeshKey, Section> retainedMeshes = new LinkedHashMap<>();
    private final NavigableMap<Long, RetainedMeshKey> retainedMeshOrder = new TreeMap<>();
    private final IdentityHashMap<Object, Integer> retainedProofReferences = new IdentityHashMap<>();
    private long retainedProofBytes;
    private GpuSampler terrainSampler;
    private ByteBufferBuilder translucentSorting;
    private boolean rgss;
    private int anisotropy;
    private boolean ambientOcclusion;
    private PortalTerrainMaterials shadedMaterials;
    private boolean drawingShaded;
    private int recursionCeiling = PortalRenderTargets.DEPTHS;
    private final StreamedProjectionPlan plan = new StreamedProjectionPlan();
    private final List<Portal> planned = new ArrayList<>();
    private final List<ProjectionRow> tableRows = new ArrayList<>();
    private ProjectionTableBuffer table;
    private boolean tableFrame;
    private MergedStreamedRenderer merged;
    private final List<MergedProjection> mergedRows = new ArrayList<>();
    private WormholesClientConfig.StreamedViewPath streamedViewPath = WormholesClientConfig.StreamedViewPath.PER_PROJECTION;
    /** Whether any portal has a style; while none does, frames never look at styles. */
    private boolean anyStyled;
    private int styleRevision = -1;
    private long styleNanos;

    private ClientPortalRenderer() {
    }

    public static ClientPortalRenderer instance() {
        return INSTANCE;
    }

    /** The renderer shading streamed views on this client. */
    public StreamedShading streamedShading() {
        return shading;
    }

    /** Whether that renderer shaded the views of the last prepared frame. */
    public boolean streamedShadingActive() {
        return shadingActive;
    }

    /** The path the last prepared frame drew its streamed views with. */
    public WormholesClientConfig.StreamedViewPath streamedViewPath() {
        return streamedViewPath;
    }

    static long retainedMeshBudget(long remainingNanos, int pendingBuilds) {
        return pendingBuilds < BUILD_SLOTS ? remainingNanos / 2 : remainingNanos;
    }

    public String debugLine() {
        int sections = 0;
        int failures = 0;
        for (Portal portal : portals.values()) {
            sections += portal.sections.size();
            failures += portal.failure == null ? 0 : 1;
        }
        return "gpu=" + portals.size() + "/" + visible.size() + " mesh=" + sections + " pending=" + pendingBuilds
            + " gpuKiB=" + (gpuBytes >> 10) + " targetKiB=" + (targets.bytes() >> 10) + " unavailable=" + failures;
    }

    public int drawnViews() {
        return visible.size();
    }

    public NativeProof nativeProof() {
        int sections = 0;
        int unavailable = 0;
        for (Portal portal : portals.values()) {
            sections += portal.sections.size();
            if (!portal.active || portal.failure != null) {
                unavailable++;
            }
        }
        return new NativeProof(preparedFrame, terrainFrames, terrainDraws, lastTerrainFrame, visible.size(), sections, unavailable,
            lastAffineRevision);
    }

    /**
     * What the last prepared frame did with a portal's style: whether the portal held a projection table row, whether it
     * was drawn from its surface, and its surface's captures with the last one's blend weight and capture times.
     */
    public StyleProof styleProof(int portalKey) {
        Portal portal = portals.get(portalKey);
        if (portal == null) {
            return null;
        }
        StyleSurface surface = portal.surface;
        return new StyleProof(portal.planIndex >= 0, portal.surfaceFrame == preparedFrame, surface == null ? 0L : surface.captures(),
            surface == null ? 0.0f : surface.weight(), surface == null ? 0L : surface.capturedNanos(), surface == null ? 0L : surface.previousNanos());
    }

    public record StyleProof(boolean planned, boolean surfaceDrawn, long captures, float weight, long capturedNanos, long previousNanos) {}

    public record NativeProof(long preparedFrame, long terrainFrames, long terrainDraws, long lastTerrainFrame, int visiblePortals,
                              int meshSections, int unavailablePortals, long lastAffineRevision) {}

    public ShapeMesh apertureShape(int portalKey) {
        Portal portal = portals.get(portalKey);
        return portal == null || portal.apertureMesh == null ? null : portal.apertureShape;
    }

    public boolean available(int portalKey) {
        Portal portal = portals.get(portalKey);
        if (portal == null || !sourceCurrent(portal.scene, activeLevel())) {
            return false;
        }
        retry(portal, System.nanoTime());
        return portal.active;
    }

    public boolean coversEndPortalSurface(BlockPos position) {
        for (Portal portal : portals.values()) {
            if (!sourceCurrent(portal.scene, activeLevel())) {
                continue;
            }
            ApertureDescriptor geometry = portal.scene.geometry();
            if (portal.active && portal.rendered && geometry.parentPortalKey() == 0
                && geometry.kind() == ApertureKind.VANILLA_REPLACEMENT
                && geometry.facingDirection().y() != 0
                && geometry.containsCell(position.getX(), position.getY(), position.getZ())) {
                return true;
            }
        }
        return false;
    }

    public void featureFailed(int portalKey, Throwable failure) {
        Portal portal = portals.get(portalKey);
        if (portal != null) {
            fail(portal, Failure.FEATURES, failure);
        }
    }

    public void featuresReady(int portalKey) {
        Portal portal = portals.get(portalKey);
        if (portal != null) {
            recovered(portal, Failure.FEATURES);
        }
    }

    public void captureProjection(Matrix4f projection) {
        frameProjection.set(projection);
    }

    public void replaceScene(int portalKey, PortalScene scene) {
        remove(portalKey);
        portals.put(portalKey, new Portal(portalKey, scene));
        followStyles();
    }

    public void refreshScene(int portalKey, PortalScene scene, boolean resetHistory) {
        Portal portal = portals.get(portalKey);
        if (portal == null) {
            replaceScene(portalKey, scene);
            return;
        }
        boolean changed = !portal.geometry.sameSurface(scene.geometry());
        portal.scene = scene;
        portal.restoreSequence = 0L;
        followStyles();
        if (!changed) {
            if (!apertureSettingsCurrent(portal)) {
                closeAperture(portal);
            }
            return;
        }
        portal.updateGeometry();
        closeAperture(portal);
        if (portal.parentClip != null) {
            portal.parentClip.close();
            portal.parentClip = null;
        }
    }

    public void remove(int portalKey) {
        Portal removed = portals.remove(portalKey);
        if (removed != null) {
            removed.active = false;
            release(removed);
            followStyles();
        }
    }

    /** Recounts styled portals when scenes change, and frees the surface of every portal whose style was cleared. */
    private void followStyles() {
        boolean styled = false;
        for (Portal portal : portals.values()) {
            if (!portal.scene.style().isNone()) {
                styled = true;
            } else {
                portal.styled = false;
                portal.styledTree = false;
                closeSurface(portal);
            }
        }
        if (!styled) {
            for (Portal portal : portals.values()) {
                portal.styledTree = false;
            }
        }
        anyStyled = styled;
    }

    private static void closeSurface(Portal portal) {
        if (portal.surface != null) {
            portal.surface.close();
            portal.surface = null;
        }
    }

    /**
     * Whether a styled aperture shows its live view: the eye is within {@link #STYLE_LIVE_DISTANCE} of its opening, or a
     * seamless crossing through it is under way.
     */
    public static boolean styleLive(ApertureDescriptor geometry, Vec3d eye) {
        if (PortalSurface.of(geometry).distance(eye) <= STYLE_LIVE_DISTANCE) {
            return true;
        }
        WormholesClient client = WormholesClient.instance();
        PortalViews.Crossing crossing = client == null ? null : client.seamlessTravel().crossing();
        return crossing != null && crossing.surface().geometry().sameSurface(geometry);
    }

    /**
     * Marks the portals drawn from a style surface this frame and the roots whose trees hold one; those trees draw with
     * per-projection passes while every other tree keeps the frame's path. Affine apertures, full-world views and shader
     * pack frames show their live view.
     */
    private void markStyled() {
        styleNanos = System.nanoTime();
        Vec3d eye = new Vec3d(rootCamera.pos.x, rootCamera.pos.y, rootCamera.pos.z);
        for (Portal portal : portals.values()) {
            portal.styled = false;
            portal.styledTree = false;
        }
        for (Portal portal : portals.values()) {
            if (portal.scene.style().isNone() || portal.scene.affine() != null || portal.scene.fullWorld() || shadedMaterials != null) {
                continue;
            }
            if (portal.scene.geometry().parentPortalKey() == 0 && styleLive(portal.geometry, eye)) {
                if (portal.surface != null) {
                    portal.surface.forget();
                }
                continue;
            }
            portal.styled = true;
            Portal root = portal;
            for (int depth = 0; depth < PortalRenderTargets.DEPTHS && root.scene.geometry().parentPortalKey() != 0; depth++) {
                Portal parent = portals.get(root.scene.geometry().parentPortalKey());
                if (parent == null) {
                    break;
                }
                root = parent;
            }
            root.styledTree = true;
        }
    }

    public void clear() {
        discardFrame();
        clearRetainedMeshes();
        releaseFrameTargets();
        for (Portal portal : portals.values()) {
            portal.active = false;
            release(portal);
        }
        portals.clear();
        anyStyled = false;
        clearRetainedMeshes();
        finishBuilds();
        visible.clear();
        buildDemand.clear();
        residentBuilds = 0;
        lastBuildPortal = 0;
        buildBudgetNanos = BUILD_DISPATCH_NANOS;
        if (terrainSampler != null) {
            terrainSampler.close();
            terrainSampler = null;
        }
        CoatingUniforms.clear();
    }

    /**
     * Marks a section changed, or a neighbour whose mesh read the change. A neighbour without a mesh, built or building,
     * is left alone: it reads current content whenever it is meshed.
     */
    public void invalidate(int portalKey, long sectionKey, boolean changed) {
        Portal portal = portals.get(portalKey);
        if (portal == null) {
            return;
        }
        Section displayed = portal.sections.get(sectionKey);
        if (!changed && displayed == null && !portal.building.contains(sectionKey)) {
            return;
        }
        if (changed && portal.failure == Failure.CONTENT) {
            portal.active = true;
        }
        portal.evicted.remove(sectionKey);
        if (displayed != null) {
            displayed.identity = null;
        }
        if (changed) {
            portal.dirty.addAndMoveToFirst(sectionKey);
        } else {
            portal.dirty.add(sectionKey);
        }
    }

    public void resourcesReady() {
        RenderSystem.assertOnRenderThread();
        PortalPipelines replacement = null;
        try {
            resourceReload();
            shading = PortalBackends.streamedShading();
            shading.prepare();
            replacement = new PortalPipelines(shading.colorFormat());
            replacement.prepare();
            pipelines = replacement;
        } catch (RuntimeException | LinkageError failure) {
            if (replacement != null) {
                try {
                    replacement.close();
                } catch (RuntimeException cleanupFailure) {
                    failure.addSuppressed(cleanupFailure);
                }
            }
            LOGGER.error("Could not prepare vanilla portal pipelines after resource loading", failure);
        }
    }

    /** The pipelines follow the colour format of the targets they draw into, which the shading renderer may change between frames. */
    private void followColorFormat(GpuFormat colorFormat) {
        if (pipelines == null || pipelines.colorFormat() == colorFormat) {
            return;
        }
        PortalPipelines replacement = new PortalPipelines(colorFormat);
        try {
            replacement.prepare();
        } catch (RuntimeException | LinkageError failure) {
            replacement.close();
            throw failure;
        }
        PortalPipelines previous = pipelines;
        pipelines = replacement;
        previous.close();
    }

    public void resourceReload() {
        try {
            invalidateMeshes();
        } finally {
            closePipelines();
        }
    }

    public void close() {
        RenderSystem.assertOnRenderThread();
        try {
            clear();
        } finally {
            closePipelines();
            stats.close();
        }
    }

    public void finishBuilds() {
        MeshCompletion completion;
        while ((completion = meshCompletions.poll()) != null) {
            finish(completion.portal(), completion.key(), completion.revision(), completion.generation(), completion.identity(), completion.mesh(), completion.failure());
        }
    }

    public void discardFrame() {
        visible.clear();
        shaded.clear();
        buildDemand.clear();
        shadedMaterials = null;
        portalLayer = null;
        portalViewDepth = null;
        frameLevel = null;
        for (Portal portal : portals.values()) {
            portal.rendered = false;
            portal.rendering = false;
            portal.target = null;
        }
    }

    private static ClientLevel activeLevel() {
        Minecraft minecraft = Minecraft.getInstance();
        return minecraft == null ? null : minecraft.level;
    }

    static boolean sourceCurrent(PortalScene scene, ClientLevel level) {
        ClientLevel owner = scene.sourceLevel();
        return !scene.sourceExpired() && (owner == null || owner == level);
    }

    private static boolean streamedContext() {
        WormholesClient client = WormholesClient.instance();
        return !PortalStencilRenderer.instance().nested() && (client == null
            || client.viewsAttachedTo(activeLevel()) && !client.seamlessTravel().view().active());
    }

    private boolean frameCurrent() {
        if (PortalStencilRenderer.instance().nested()) {
            return false;
        }
        ClientLevel level = activeLevel();
        if (frameLevel != level || !streamedContext()) {
            discardFrame();
            return false;
        }
        for (Portal portal : visible) {
            if (!sourceCurrent(portal.scene, level)) {
                discardFrame();
                return false;
            }
        }
        for (Portal portal : shaded) {
            if (!sourceCurrent(portal.scene, level)) {
                discardFrame();
                return false;
            }
        }
        return true;
    }

    public void prepare(CameraRenderState camera, GpuBufferSlice fog) {
        if (PortalShaderScope.shadowPass()) {
            return;
        }
        if (!PortalStencilRenderer.instance().nested()) {
            stats.beginFrame();
        }
        if (!streamedContext()) {
            if (!PortalStencilRenderer.instance().nested()) {
                discardFrame();
            }
            return;
        }
        stats.phase(FramePhase.OTHER);
        preparedFrame++;
        frameTerrainDraws = 0L;
        frameLevel = activeLevel();
        shaded.clear();
        shadedMaterials = null;
        stats.phase(FramePhase.BUILDS);
        finishBuilds();
        stats.endPhase(FramePhase.BUILDS);
        this.camera = camera;
        this.rootCamera = camera;
        visible.clear();
        buildDemand.clear();
        try {
            if (PortalShaderScope.shaders()) {
                IrisViewPipelines.beginMeshPreparation();
            }
            retryUnavailable(System.nanoTime());
            if (!hasActivePortals() || pipelines == null) {
                releaseFrameTargets();
                return;
            }
            try (PortalShaderScope scope = PortalShaderScope.rendering();
                 PortalTextureScope.Batch textures = PortalTextureScope.batch();
                 PortalFramebufferScope framebuffer = PortalFramebufferScope.capture()) {
                prepareFrame(fog);
            }
        } catch (RuntimeException failure) {
            failFrame(failure);
        } finally {
            tableFrame = false;
            buildDemand.clear();
            RenderSystem.setShaderFog(fog);
            this.camera = rootCamera;
            stats.endPhase(FramePhase.OTHER);
        }
    }

    private void invalidateMeshes() {
        clearRetainedMeshes();
        buildDemand.clear();
        releaseFrameTargets();
        for (Portal portal : portals.values()) {
            portal.generation++;
            portal.materials = PortalTerrainMaterials.VANILLA;
            portal.evicted.clear();
            release(portal);
            for (LongIterator iterator = portal.scene.sectionKeys().iterator(); iterator.hasNext();) {
                portal.dirty.add(iterator.nextLong());
            }
        }
        clearRetainedMeshes();
        models = null;
    }

    private void closePipelines() {
        PortalPipelines previous = pipelines;
        pipelines = null;
        if (previous != null) {
            previous.close();
        }
    }

    private boolean hasActivePortals() {
        for (Portal portal : portals.values()) {
            if (portal.active && sourceCurrent(portal.scene, activeLevel())) {
                return true;
            }
        }
        return false;
    }

    private void prepareFrame(GpuBufferSlice fog) {
        buildBudgetNanos = BUILD_DISPATCH_NANOS;
        Minecraft minecraft = Minecraft.getInstance();
        BlockStateModelSet currentModels = minecraft.getModelManager().getBlockStateModelSet();
        boolean currentAmbientOcclusion = minecraft.options.ambientOcclusion().get();
        if (models != currentModels || currentAmbientOcclusion != ambientOcclusion) {
            invalidateMeshes();
            models = currentModels;
            ambientOcclusion = currentAmbientOcclusion;
        }
        rgss = minecraft.options.textureFiltering().get() == TextureFilteringMethod.RGSS;
        int requestedAnisotropy = minecraft.options.textureFiltering().get() == TextureFilteringMethod.ANISOTROPIC
            ? minecraft.options.maxAnisotropyValue() : 1;
        if (terrainSampler == null || requestedAnisotropy != anisotropy) {
            if (terrainSampler != null) {
                terrainSampler.close();
            }
            anisotropy = requestedAnisotropy;
            terrainSampler = RenderSystem.getDevice().createSampler(AddressMode.CLAMP_TO_EDGE, AddressMode.CLAMP_TO_EDGE,
                FilterMode.LINEAR, FilterMode.LINEAR, anisotropy, OptionalDouble.empty());
        }
        RenderSystem.setShaderFog(fog);
        shadedMaterials = shadedMaterials();
        shadingActive = shading.active();
        targets.colorFormat(shading.colorFormat());
        followColorFormat(shading.colorFormat());
        RenderTarget main = ClientRenderAccess.mainTarget(minecraft);
        frameWidth = main.width;
        frameHeight = main.height;
        RenderDimensions dimensions = new RenderDimensions(main.width, main.height, 0);
        portalLayer = null;
        portalViewDepth = null;
        if (layerMesh == null) {
            layerMesh = fullscreenMesh();
        }
        for (Portal portal : portals.values()) {
            portal.rendered = false;
            portal.rendering = false;
            portal.target = null;
            portal.planIndex = -1;
            portal.tableRow = -1;
            portal.planParent = null;
            portal.plannedDemand = null;
            portal.plannedEnvironment = false;
        }
        if (styleRevision != ClientPortal.styleRevision()) {
            styleRevision = ClientPortal.styleRevision();
            followStyles();
        }
        if (anyStyled) {
            markStyled();
        }
        stats.gpuStart();
        tableFrame = planTable(minecraft, dimensions);
        for (Portal portal : portals.values()) {
            if (streamedViewPath != WormholesClientConfig.StreamedViewPath.MERGED && streamedRoot(portal, minecraft)) {
                renderRoot(portal, main, dimensions);
            }
        }
        if (streamedViewPath == WormholesClientConfig.StreamedViewPath.MERGED) {
            renderMerged(main, dimensions);
            if (anyStyled) {
                for (Portal portal : portals.values()) {
                    if (portal.styledTree && streamedRoot(portal, minecraft)) {
                        renderRoot(portal, main, dimensions);
                    }
                }
            }
        }
        stats.gpuStop();
        if (shadedMaterials != null) {
            for (IrisMeshCamera selected : selectedShadedCameras(PortalStencilRenderer.instance().streamedPreparationBudget())) {
                IrisViewPipelines.prepareMesh(selected);
            }
        }
        stats.phase(FramePhase.RESIDENCY);
        warmUndrawnViews(minecraft, dimensions);
        stats.endPhase(FramePhase.RESIDENCY);
        stats.phase(FramePhase.BUILDS);
        dispatchBuilds();
        stats.endPhase(FramePhase.BUILDS);
        for (Portal portal : portals.values()) {
            if (!portal.rendered) {
                releaseTarget(portal);
            }
        }
        targets.endFrame();
        if (merged != null) {
            merged.endFrame();
        }
        this.camera = rootCamera;
    }

    /**
     * Draws one root tree and composites it into the layer. A tree holding a styled portal draws with per-projection
     * passes, since its views are not drawn on every frame the table plans.
     */
    private void renderRoot(Portal portal, RenderTarget main, RenderDimensions dimensions) {
        boolean table = tableFrame;
        if (portal.styledTree) {
            tableFrame = false;
        }
        try {
            if (!renderTree(portal, new Matrix4d(), null, null, dimensions) || shadedMaterials != null) {
                return;
            }
            stats.gpuMark(GpuSpan.DESTINATION);
            stats.phase(FramePhase.PASS_ENCODE);
            if (portalLayer == null) {
                portalLayer = targets.layer(main.width, main.height);
                try (RenderPass clear = PortalPasses.open(() -> "Wormholes portal layer clear",
                    portalLayer.getColorTextureView(), Optional.of(new Vector4f(0.0f)), portalLayer.getDepthTextureView(), OptionalDouble.of(0.0))) {
                }
            }
            visible.add(portal);
            try (RenderPass pass = PortalPasses.open(() -> "Wormholes aperture layer",
                portalLayer.getColorTextureView(), Optional.empty(), portalLayer.getDepthTextureView(), OptionalDouble.empty())) {
                composite(portal, null, pass);
            }
            captureViewDepth(portal, main);
            stats.endPhase(FramePhase.PASS_ENCODE);
            stats.gpuMark(GpuSpan.APERTURE);
        } finally {
            tableFrame = table;
        }
    }

    private List<IrisMeshCamera> selectedShadedCameras(int budget) {
        List<IrisMeshCamera> cameras = new ArrayList<>(budget);
        RenderDimensions dimensions = new RenderDimensions(frameWidth, frameHeight, 0);
        for (Portal portal : shaded) {
            if (cameras.size() == budget) {
                break;
            }
            cameras.add(meshCamera(portal));
            int ceiling = branchCeiling(PortalRenderTargets.DEPTHS, 0, portal.scene.geometry().recursionDepth());
            Matrix4d toRoot = new Matrix4d(portal.contentToRoot).mul(PortalProjection.destinationToSource(portal.scene.environment().transform()));
            collectShadedCameras(portal.key, toRoot, portal.viewport, childDimensions(dimensions), ceiling, budget, cameras);
        }
        return cameras;
    }

    private void collectShadedCameras(int parent, Matrix4d toRoot, PortalViewport parentViewport, RenderDimensions dimensions,
                                     int ceiling, int budget, List<IrisMeshCamera> cameras) {
        if (dimensions.depth() >= Math.min(ceiling, PortalRenderTargets.DEPTHS) || cameras.size() == budget) {
            return;
        }
        for (Portal portal : portals.values()) {
            if (portal.scene.geometry().parentPortalKey() != parent || !portal.active || !sourceCurrent(portal.scene, frameLevel)
                || portal.scene.environment() == null || !streamedGeometry(portal)) {
                continue;
            }
            StreamDemand demand = selectPortal(portal, rootCamera, toRoot, frameProjection, parentViewport, dimensions,
                CLIP_DEPTH, false, null);
            if (demand == null) {
                continue;
            }
            cameras.add(meshCamera(portal));
            if (cameras.size() == budget) {
                return;
            }
            collectShadedCameras(portal.key,
                new Matrix4d(demand.contentToRoot()).mul(PortalProjection.destinationToSource(portal.scene.environment().transform())),
                demand.viewport(), childDimensions(dimensions), branchCeiling(ceiling, dimensions.depth(), portal.scene.geometry().recursionDepth()),
                budget, cameras);
            if (cameras.size() == budget) {
                return;
            }
        }
    }

    public boolean nestedViews(int parentKey, ClientLevel home, int depth, int ceiling) {
        Portal parent = portals.get(parentKey);
        if (parent == null || !sourceCurrent(parent.scene, home) || depth >= ceiling || pipelines == null) {
            return false;
        }
        for (Portal portal : portals.values()) {
            if (streamedChild(portal.scene.geometry(), parentKey, depth, ceiling,
                PortalStencilRenderer.instance().claimsChild(portal.key)) && portal.active && sourceCurrent(portal.scene, home)
                && portal.scene.environment() != null) {
                return true;
            }
        }
        return false;
    }

    static boolean streamedChild(ApertureDescriptor geometry, int parentKey, int depth, int ceiling, boolean nativeChild) {
        return parentKey != 0 && geometry.parentPortalKey() == parentKey && depth < Math.min(ceiling, PortalRenderTargets.DEPTHS)
            && !nativeChild;
    }

    public void renderNested(int parentKey, ClientLevel home, CameraRenderState parentCamera, Matrix4fc projection, int depth, int ceiling) {
        if (!nestedViews(parentKey, home, depth, ceiling) || frameLevel != home) {
            return;
        }
        CameraRenderState previousCamera = camera;
        CameraRenderState previousRoot = rootCamera;
        Matrix4f previousProjection = new Matrix4f(frameProjection);
        PortalTerrainMaterials previousMaterials = shadedMaterials;
        int previousCeiling = recursionCeiling;
        boolean previousDrawing = drawingShaded;
        List<Portal> previousShaded = List.copyOf(shaded);
        List<Portal> previousDemand = List.copyOf(buildDemand);
        GpuBufferSlice previousFog = RenderSystem.getShaderFog();
        GpuBufferSlice previousGpuProjection = RenderSystem.getProjectionMatrixBuffer();
        ProjectionType previousProjectionType = RenderSystem.getProjectionType();
        try (PortalShaderScope scope = PortalShaderScope.rendering();
             PortalTextureScope.Batch textures = PortalTextureScope.batch();
             PortalFramebufferScope framebuffer = PortalFramebufferScope.capture();
             PortalStencilRenderer.StreamedScope state = PortalStencilRenderer.instance().streamedScope()) {
            rootCamera = parentCamera;
            camera = parentCamera;
            tableFrame = false;
            frameProjection.set(projection);
            shadedMaterials = shadedMaterials();
            recursionCeiling = Math.min(ceiling, PortalRenderTargets.DEPTHS);
            drawingShaded = false;
            shaded.clear();
            buildDemand.clear();
            RenderTarget main = ClientRenderAccess.mainTarget(Minecraft.getInstance());
            RenderDimensions dimensions = new RenderDimensions(main.width, main.height, depth);
            renderNestedContent(parentKey, dimensions);
            dispatchBuilds();
        } finally {
            shaded.clear();
            shaded.addAll(previousShaded);
            buildDemand.clear();
            buildDemand.addAll(previousDemand);
            shadedMaterials = previousMaterials;
            drawingShaded = previousDrawing;
            recursionCeiling = previousCeiling;
            frameProjection.set(previousProjection);
            rootCamera = previousRoot;
            camera = previousCamera;
            RenderSystem.setProjectionMatrix(previousGpuProjection, previousProjectionType);
            RenderSystem.setShaderFog(previousFog);
        }
    }

    private void renderNestedContent(int parentKey, RenderDimensions dimensions) {
        RenderTarget main = ClientRenderAccess.mainTarget(Minecraft.getInstance());
        GpuBufferSlice outerProjection = RenderSystem.getProjectionMatrixBuffer();
        ProjectionType outerType = RenderSystem.getProjectionType();
        for (Portal portal : portals.values()) {
            if (!streamedChild(portal.scene.geometry(), parentKey, dimensions.depth(), recursionCeiling,
                PortalStencilRenderer.instance().claimsChild(portal.key))) {
                continue;
            }
            resetBranch(portal, dimensions.depth());
            PortalStencil.restore(0);
            boolean rendered = renderTree(portal, new Matrix4d(), null, null, dimensions);
            if (rendered && shadedMaterials == null) {
                PortalStencil.restore(dimensions.depth());
                RenderSystem.setProjectionMatrix(outerProjection, outerType);
                try (RenderPass pass = PortalPasses.open(() -> "Wormholes nested apertures",
                    main.getColorTextureView(), Optional.empty(), main.getDepthTextureView(), OptionalDouble.empty())) {
                    composite(portal, null, pass);
                }
            }
            camera = rootCamera;
        }
        if (shadedMaterials != null) {
            drawingShaded = true;
            for (Portal portal : shaded) {
                try {
                    renderShadedTree(portal, dimensions);
                } catch (RuntimeException failure) {
                    fail(portal, Failure.FRAME, failure);
                }
            }
        }
    }

    private void resetBranch(Portal portal, int depth) {
        portal.rendered = false;
        portal.rendering = false;
        if (depth + 1 >= PortalRenderTargets.DEPTHS) {
            return;
        }
        for (Portal child : portals.values()) {
            if (child.scene.geometry().parentPortalKey() == portal.key) {
                resetBranch(child, depth + 1);
            }
        }
    }

    public boolean shadedViews() {
        return frameCurrent() && shadedMaterials != null && !shaded.isEmpty();
    }

    public void renderShadedViews() {
        if (!frameCurrent()) {
            return;
        }
        boolean previousDrawing = drawingShaded;
        drawingShaded = true;
        try {
            for (Portal portal : shaded) {
                if (!sourceCurrent(portal.scene, frameLevel) || !portal.active || portal.apertureMesh == null || portal.environment == null) {
                    continue;
                }
                try {
                    renderShadedTree(portal, new RenderDimensions(frameWidth, frameHeight, 0));
                } catch (RuntimeException failure) {
                    fail(portal, Failure.FRAME, failure);
                }
            }
        } finally {
            shaded.clear();
            drawingShaded = previousDrawing;
            camera = rootCamera;
        }
    }

    private void renderShadedTree(Portal portal, RenderDimensions dimensions) {
        if (!PortalStencilRenderer.instance().canDrawShadedView() || !streamedGeometry(portal)) {
            return;
        }
        if (!IrisViewPipelines.prepareMesh(meshCamera(portal))) {
            PortalStencilRenderer.instance().skipView();
            return;
        }
        PortalShaderCamera shaderCamera = new PortalShaderCamera(portal.scene.environment(), portal.contentCamera);
        PortalStencilRenderer stencil = PortalStencilRenderer.instance();
        stencil.shadedView(portal.apertureMesh, portal.affine != null || portal.aperture.hasShape(), apertureView(portal),
            portal.scene.coating(), portal.scene.geometry().mirror(), shaderCamera,
            () -> drawShadedBranch(portal, shaderCamera, dimensions));
    }

    private void drawShadedBranch(Portal portal, PortalShaderCamera shaderCamera, RenderDimensions dimensions) {
        PortalStencilRenderer stencil = PortalStencilRenderer.instance();
        try (PortalStencilRenderer.StreamedScope state = stencil.streamedScope()) {
            drawShaded(portal, shaderCamera, dimensions);
        }
        int previousCeiling = recursionCeiling;
        recursionCeiling = branchCeiling(previousCeiling, dimensions.depth(), portal.scene.geometry().recursionDepth());
        try {
            if (dimensions.depth() + 1 >= recursionCeiling) {
                return;
            }
            Matrix4d childSpace = new Matrix4d(portal.contentToRoot)
                .mul(PortalProjection.destinationToSource(portal.scene.environment().transform()));
            boolean captured = false;
            for (Portal child : portals.values()) {
                if (child.scene.geometry().parentPortalKey() != portal.key) {
                    continue;
                }
                if (renderTree(child, childSpace, childViewport(portal, dimensions), portal.coverage, childDimensions(dimensions))) {
                    if (!captured) {
                        stencil.captureShadedLayer();
                        captured = true;
                    }
                    renderShadedTree(child, childDimensions(dimensions));
                }
                camera = portal.contentCamera;
            }
        } finally {
            recursionCeiling = previousCeiling;
            camera = portal.camera;
        }
    }

    static int branchCeiling(int inherited, int depth, int requested) {
        return Math.min(inherited, depth + Math.max(1, requested));
    }

    private static boolean streamedGeometry(Portal portal) {
        return !portal.sections.isEmpty();
    }

    public void composite(RenderPass pass) {
        if (PortalShaderScope.shadowPass() || PortalShaderScope.shaders() || !frameCurrent()) {
            return;
        }
        stats.phase(FramePhase.OTHER);
        stats.phase(FramePhase.PASS_ENCODE);
        compositeLayer(stats.counted(pass));
        stats.endPhase(FramePhase.PASS_ENCODE);
        stats.endPhase(FramePhase.OTHER);
    }

    public void compositeAfterShaders() {
        if (PortalStencilRenderer.instance().nested() || !PortalShaderScope.shaders()) {
            return;
        }
        if (!frameCurrent() || layerMesh == null || visible.isEmpty() || portalLayer == null) {
            return;
        }
        RenderTarget main = ClientRenderAccess.mainTarget(Minecraft.getInstance());
        try (PortalFramebufferScope framebuffer = PortalFramebufferScope.capture();
             RenderPass pass = PortalPasses.open(() -> "Wormholes shader apertures",
                 main.getColorTextureView(), Optional.empty(), main.getDepthTextureView(), OptionalDouble.empty())) {
            compositeLayer(pass);
        }
    }

    private void compositeLayer(RenderPass pass) {
        try {
            if (layerMesh == null) {
                return;
            }
            try (PortalShaderScope scope = PortalShaderScope.rendering()) {
                if (!visible.isEmpty() && portalLayer != null) {
                    drawLayer(pass, portalLayer);
                    if (frameTerrainDraws > 0L && lastTerrainFrame != preparedFrame) {
                        boolean terrainComposited = false;
                        for (Portal portal : visible) {
                            if (portal.lastCompositeFrame != preparedFrame) {
                                continue;
                            }
                            terrainComposited = true;
                            if (portal.affine != null) {
                                lastAffineRevision = portal.affine.sample().sampleRevision();
                            }
                        }
                        if (terrainComposited) {
                            terrainFrames++;
                            lastTerrainFrame = preparedFrame;
                        }
                    }
                }
            }
        } catch (RuntimeException failure) {
            failFrame(failure);
        } finally {
            camera = rootCamera;
        }
    }

    private void captureViewDepth(Portal portal, RenderTarget main) {
        if (portalViewDepth == null) {
            portalViewDepth = targets.viewDepth(main.width, main.height);
            try (RenderPass clear = PortalPasses.open(() -> "Wormholes view depth clear",
                portalViewDepth.getColorTextureView(), Optional.of(new Vector4f(0.0f)), portalViewDepth.getDepthTextureView(), OptionalDouble.of(0.0))) {
            }
        }
        camera = portal.camera;
        boolean shaped = portal.affine != null || portal.aperture.hasShape();
        boolean surface = surfaceDrawn(portal);
        GpuBufferSlice contentToRoot = tableFrame || surface ? null
            : targets.viewDepthTransform().getBuffer(new Matrix4f(frameProjection).mul(clippedProjection(portal).invert()));
        GpuBufferSlice transform = portal.affine == null
            ? transform(portal.scene.geometry().originX(), portal.scene.geometry().originY(), portal.scene.geometry().originZ())
            : RenderSystem.getDynamicUniforms().writeTransform(affineApertureView(portal));
        try (RenderPass pass = PortalPasses.open(() -> "Wormholes view depth",
            portalViewDepth.getColorTextureView(), Optional.empty(), portalViewDepth.getDepthTextureView(), OptionalDouble.empty())) {
            if (surface) {
                // a captured view shows a picture on the aperture, so the aperture plane is its depth
                pass.setPipeline(pipelines.surface(shaped, pass));
                RenderSystem.bindDefaultUniforms(pass);
                pass.setUniform("DynamicTransforms", transform);
                pass.setUniform("Portal", portal.compositeUniform);
                portal.surface.bind(pass);
                portal.apertureMesh.draw(pass);
                return;
            }
            if (tableFrame) {
                pass.setPipeline(pipelines.tableViewDepth(shaped, pass));
                RenderSystem.bindDefaultUniforms(pass);
                pass.setUniform("DynamicTransforms", transform);
                table.bind(pass, portal.tableRow);
            } else {
                pass.setPipeline(PortalPasses.compiled(shaped ? StencilPipelines.VIEW_DEPTH_SHAPED : StencilPipelines.VIEW_DEPTH, pass));
                RenderSystem.bindDefaultUniforms(pass);
                pass.setUniform("DynamicTransforms", transform);
                pass.setUniform("Portal", portal.compositeUniform);
                pass.setUniform("ViewDepth", contentToRoot);
            }
            pass.setUniform("Sampler0", portal.target.getDepthTextureView(), sampler());
            portal.apertureMesh.draw(pass);
        }
    }

    /**
     * The layer writes each aperture's own plane so later world draws sort against the portal surface. Once they have finished, replace it
     * with the depth of what the aperture shows: anything reading the depth buffer afterwards to reproject, such as temporal upscaling,
     * then moves the view's pixels with the scene behind the aperture instead of smearing them across a flat surface.
     */
    public void publishViewDepth() {
        if (PortalShaderScope.shaders() || !frameCurrent() || visible.isEmpty() || layerMesh == null || portalLayer == null || portalViewDepth == null) {
            return;
        }
        RenderTarget main = ClientRenderAccess.mainTarget(Minecraft.getInstance());
        if (main.getDepthTexture() == null || main.width != portalLayer.width || main.height != portalLayer.height) {
            return;
        }
        stats.phase(FramePhase.OTHER);
        stats.gpuStart();
        stats.phase(FramePhase.PASS_ENCODE);
        TextureTarget copy = targets.depthCopy(main.width, main.height, main.getDepthTexture().getFormat());
        depthCopy.copy(main.getDepthTexture(), copy.getDepthTexture(), main.width, main.height);
        try (RenderPass pass = PortalPasses.open(() -> "Wormholes view depth publish", main.getColorTextureView(), Optional.empty(),
            main.getDepthTextureView(), OptionalDouble.empty())) {
            pass.setPipeline(PortalPasses.compiled(StencilPipelines.DEPTH_PUBLISH, pass));
            RenderSystem.bindDefaultUniforms(pass);
            pass.setUniform("Sampler0", portalLayer.getDepthTextureView(), sampler());
            pass.setUniform("Sampler1", copy.getDepthTextureView(), sampler());
            pass.setUniform("Sampler2", portalViewDepth.getDepthTextureView(), sampler());
            layerMesh.draw(pass);
        }
        stats.endPhase(FramePhase.PASS_ENCODE);
        stats.gpuMark(GpuSpan.PUBLISH);
        stats.gpuStop();
        stats.endPhase(FramePhase.OTHER);
    }

    private void drawLayer(RenderPass pass, RenderTarget layer) {
        pass.setPipeline(pipelines.layer(pass));
        RenderSystem.bindDefaultUniforms(pass);
        pass.setUniform("Sampler0", layer.getColorTextureView(), sampler());
        pass.setUniform("Sampler1", layer.getDepthTextureView(), sampler());
        layerMesh.draw(pass);
    }

    private void failFrame(RuntimeException failure) {
        for (Portal portal : portals.values()) {
            fail(portal, Failure.FRAME, failure);
        }
        visible.clear();
    }

    /**
     * Queues mesh builds for attached root views that did not draw this frame, selected as if the viewer faced each
     * aperture, so a view turned to suddenly already has its meshes. A view rooted in the level an armed crossing lands
     * in is warmed from the eye carried through that crossing, so it is ready on the first frame after the swap. Builds
     * go through the same dispatch as drawn views.
     */
    private void warmUndrawnViews(Minecraft minecraft, RenderDimensions dimensions) {
        if (shadedMaterials != null || PortalStencilRenderer.instance().nested()) {
            return;
        }
        Map<ClientLevel, Vec3> eyes = new IdentityHashMap<>();
        eyes.put(minecraft.level, rootCamera.pos);
        WormholesClient client = WormholesClient.instance();
        if (client != null) {
            for (TravelMessage.TravelBegin arm : client.seamlessTravel().arms()) {
                ClientLevel landing = arm.resident() ? client.seamlessTravel().residents().level(arm.levelHandle()) : null;
                if (landing != null && landing != minecraft.level) {
                    Vec3d carried = arm.destinationToSource().inverse().point(new Vec3d(rootCamera.pos.x, rootCamera.pos.y, rootCamera.pos.z));
                    eyes.putIfAbsent(landing, new Vec3(carried.x(), carried.y(), carried.z()));
                }
            }
        }
        CameraRenderState previous = camera;
        try {
            for (Portal portal : portals.values()) {
                ClientLevel root = portal.scene.sourceLevel() == null ? minecraft.level : portal.scene.sourceLevel();
                Vec3 eye = root == minecraft.level ? eyes.get(root) : arrivalSide(portal, eyes.get(root));
                if (eye == null || portal.rendered || !portal.active || portal.scene.environment() == null || portal.scene.sourceExpired()
                    || portal.scene.fullWorld() || portal.scene.geometry().parentPortalKey() != 0 || buildDemand.contains(portal)
                    || PortalStencilRenderer.instance().claims(portal.scene.geometry())) {
                    continue;
                }
                try {
                    portal.updateAffine();
                    StreamedViewWarmup.Facing facing = StreamedViewWarmup.facing(rootCamera, eye, portal.bounds,
                        dimensions.width() / (float) dimensions.height(), WARM_NEAR, Math.max(WARM_NEAR * 2.0F, rootCamera.depthFar));
                    if (facing == null) {
                        continue;
                    }
                    StreamDemand demand = selectPortal(portal, facing.camera(), new Matrix4d(), facing.projection(), null, dimensions, CLIP_DEPTH,
                        false, null);
                    if (demand == null) {
                        continue;
                    }
                    portal.contentCamera = demand.contentCamera();
                    portal.cullFrustum = demand.viewport().frustum(demand.contentCamera(), facing.projection(), dimensions.width(), dimensions.height());
                    camera = portal.contentCamera;
                    materialContext(portal, shadingActive ? PortalTerrainMaterials.PER_PIXEL : PortalTerrainMaterials.VANILLA);
                    maintain(portal);
                } catch (RuntimeException failure) {
                    fail(portal, Failure.FRAME, failure);
                }
            }
        } finally {
            camera = previous;
        }
    }

    /**
     * An eye carried through a crossing that has not happened yet lies behind the aperture it will come out of; mirrored
     * through the aperture plane it stands on the side the view is seen from after the swap.
     */
    private static Vec3 arrivalSide(Portal portal, Vec3 eye) {
        if (eye == null) {
            return null;
        }
        AperturePolygon.Plane plane = portal.sourcePlane();
        double distance = plane.signedDistance(new Vec3d(eye.x, eye.y, eye.z));
        if (portal.geometry.frontSide() ? distance > 0.0D : distance < 0.0D) {
            return eye;
        }
        double scale = 2.0D * distance / (plane.x() * plane.x() + plane.y() * plane.y() + plane.z() * plane.z());
        return new Vec3(eye.x - plane.x() * scale, eye.y - plane.y() * scale, eye.z - plane.z() * scale);
    }

    private boolean streamedRoot(Portal portal, Minecraft minecraft) {
        return sourceCurrent(portal.scene, minecraft.level) && !portal.scene.fullWorld() && portal.scene.geometry().parentPortalKey() == 0
            && !PortalStencilRenderer.instance().claims(portal.scene.geometry());
    }

    private WormholesClientConfig.StreamedViewPath requestedViewPath() {
        WormholesClient client = WormholesClient.instance();
        WormholesClientConfig.StreamedViewPath requested = client == null ? WormholesClientConfig.DEFAULT_STREAMED_VIEW_PATH
            : client.config().streamedViewPathMode();
        if (requested == WormholesClientConfig.StreamedViewPath.PER_PROJECTION || shadingActive || shadedMaterials != null
            || PortalShaderScope.shaders() || PortalStencilRenderer.instance().nested() || !pipelines.prepareTable()) {
            return WormholesClientConfig.StreamedViewPath.PER_PROJECTION;
        }
        if (requested == WormholesClientConfig.StreamedViewPath.MERGED) {
            if (merged == null) {
                merged = new MergedStreamedRenderer();
            }
            return merged.prepare(pipelines.colorFormat()) ? WormholesClientConfig.StreamedViewPath.MERGED
                : WormholesClientConfig.StreamedViewPath.PER_PROJECTION;
        }
        return WormholesClientConfig.StreamedViewPath.PROJECTION_TABLE;
    }

    /**
     * Plans every streamed projection this frame draws, the same way the draw selects them, builds their table rows and
     * uploads the table once. False when the frame draws with per-projection uniform blocks instead.
     */
    private boolean planTable(Minecraft minecraft, RenderDimensions dimensions) {
        streamedViewPath = requestedViewPath();
        stats.path(streamedViewPath.key());
        if (streamedViewPath != WormholesClientConfig.StreamedViewPath.PROJECTION_TABLE
            && streamedViewPath != WormholesClientConfig.StreamedViewPath.MERGED) {
            return false;
        }
        plan.clear();
        planned.clear();
        for (Portal portal : portals.values()) {
            if (streamedRoot(portal, minecraft) && !portal.styledTree) {
                planTree(portal, null, new Matrix4d(), null, dimensions, recursionCeiling);
            }
        }
        stats.phase(FramePhase.UNIFORM_PACK);
        try {
            plan.assignRows();
            if (!ProjectionTableBuffer.fits(plan.size(), ProjectionTableBuffer.deviceMaxTexelBufferElements())) {
                streamedViewPath = WormholesClientConfig.StreamedViewPath.PER_PROJECTION;
                stats.path(streamedViewPath.key());
                return false;
            }
            tableRows.clear();
            Vector3d rootEye = new Vector3d(rootCamera.pos.x, rootCamera.pos.y, rootCamera.pos.z);
            boolean zeroToOne = ClientRenderAccess.zeroToOneDepth();
            for (int row = 0; row < plan.size(); row++) {
                planned.get(plan.index(row)).tableRow = row;
            }
            for (int row = 0; row < plan.size(); row++) {
                int index = plan.index(row);
                tableRows.add(tableRow(planned.get(index), plan.parentRow(index), plan.depth(index), row, rootEye, zeroToOne));
            }
            if (streamedViewPath == WormholesClientConfig.StreamedViewPath.MERGED) {
                return true;
            }
            if (table == null) {
                table = new ProjectionTableBuffer();
            }
            table.upload(tableRows);
            return true;
        } finally {
            stats.endPhase(FramePhase.UNIFORM_PACK);
        }
    }

    /** Mirrors {@link #renderTreeContent} and {@link #drawNestedDestinations}: the same projections, spaces and viewports. */
    private void planTree(Portal portal, Portal parent, Matrix4d toRoot, PortalViewport parentViewport, RenderDimensions dimensions, int ceiling) {
        if (!sourceCurrent(portal.scene, frameLevel) || !portal.active || portal.scene.environment() == null || portal.planIndex >= 0
            || dimensions.depth() >= Math.min(ceiling, PortalRenderTargets.DEPTHS)) {
            return;
        }
        StreamDemand demand;
        try {
            stats.phase(FramePhase.SELECT);
            demand = selectPortal(portal, rootCamera, toRoot, frameProjection, parentViewport, dimensions, CLIP_DEPTH,
                stats.counting(), parent == null ? null : parent.plannedDemand.coverage());
            stats.endPhase(FramePhase.SELECT);
            if (demand == null) {
                return;
            }
            stats.phase(FramePhase.TARGETS);
            if (!portal.apertureReady) {
                portal.apertureMesh = apertureMesh(portal);
                portal.apertureReady = true;
            }
            if (portal.environment == null) {
                portal.environment = new PortalEnvironmentRenderer();
            }
            stats.endPhase(FramePhase.TARGETS);
            stats.phase(FramePhase.ENVIRONMENT);
            portal.environment.deferLightmap(streamedViewPath == WormholesClientConfig.StreamedViewPath.MERGED);
            portal.environment.prepare(portal.scene.environment(), portal.scene.contentReach(), demand.contentCamera());
            portal.plannedEnvironment = true;
            stats.endPhase(FramePhase.ENVIRONMENT);
        } catch (RuntimeException failure) {
            fail(portal, Failure.FRAME, failure);
            return;
        }
        portal.planIndex = plan.add(parent == null ? ProjectionTable.NO_PARENT : parent.planIndex, dimensions.depth());
        planned.add(portal);
        portal.planParent = parent;
        portal.plannedDemand = demand;
        portal.plannedToRoot.set(toRoot);
        int childCeiling = branchCeiling(ceiling, dimensions.depth(), portal.scene.geometry().recursionDepth());
        Matrix4d childSpace = new Matrix4d(demand.contentToRoot()).mul(PortalProjection.destinationToSource(portal.scene.environment().transform()));
        RenderDimensions child = childDimensions(dimensions);
        PortalViewport childViewport = demand.viewport().rescale(dimensions.width(), dimensions.height(), child.width(), child.height());
        for (Portal candidate : portals.values()) {
            if (candidate.scene.geometry().parentPortalKey() == portal.key) {
                planTree(candidate, portal, childSpace, childViewport, child, childCeiling);
            }
        }
    }

    /** The row of a planned projection: what its terrain, composite, feather and view depth draws read. */
    private ProjectionRow tableRow(Portal portal, int parentRow, int depth, int row, Vector3d rootEye, boolean zeroToOne) {
        StreamDemand demand = portal.plannedDemand;
        CameraRenderState content = demand.contentCamera();
        Vector4f apertureClip = portal.planParent == null ? new Vector4f(0.0f)
            : parentClipPlane(portal, portal.planParent, portal.planParent.plannedToRoot, portal.plannedToRoot);
        Matrix4f depthToRoot = new Matrix4f(frameProjection).mul(clippedProjection(portal, demand.camera()).invert());
        FogData fog = portal.environment.fogData();
        EnvironmentState.Color feather = portal.scene.environment().fog().color();
        return StreamedProjectionRows.row(parentRow, depth, portal.key, row, demand.contentToRoot(), rootEye,
            new Vector3d(content.pos.x, content.pos.y, content.pos.z), cameraPlane(portal, content), apertureClip, demand.viewport(), zeroToOne,
            depthToRoot, StreamedProjectionRows.shade(StreamedShading.SHADE_VANILLA, 1.0f, StreamedShading.SKY_NONE, IDENTITY_TEXTURE),
            new ProjectionRow.Fog(StreamedProjectionRows.vector(fog.color), fog.environmentalStart, fog.environmentalEnd, fog.renderDistanceStart,
                fog.renderDistanceEnd, fog.skyEnd, fog.cloudEnd),
            new ProjectionRow.Feather(feather.red(), feather.green(), feather.blue(), portal.apertureFeather));
    }

    /**
     * Draws the planned projections of a merged frame: each row's destination is prepared on the CPU as a per-projection
     * frame would prepare it, then the merged renderer draws every row at once and composites the roots into the layer.
     */
    private void renderMerged(RenderTarget main, RenderDimensions dimensions) {
        mergedRows.clear();
        for (int row = 0; row < plan.size(); row++) {
            Portal portal = planned.get(plan.index(row));
            mergedRows.add(mergedProjection(portal, row, plan.parentRow(plan.index(row)), plan.depth(plan.index(row)), dimensions));
        }
        if (mergedRows.isEmpty()) {
            return;
        }
        stats.phase(FramePhase.PASS_ENCODE);
        portalLayer = targets.layer(main.width, main.height);
        portalViewDepth = targets.viewDepth(main.width, main.height);
        stats.endPhase(FramePhase.PASS_ENCODE);
        merged.render(new MergedStreamedRenderer.Frame(mergedRows, tableRows, targets, pipelines, portalLayer, portalViewDepth,
            pipelines.colorFormat(), frameProjection, rgss,
            Minecraft.getInstance().getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).textureView(), terrainSampler, layerMesh, stats));
        stats.gpuMark(GpuSpan.DESTINATION);
        for (int row = 0; row < mergedRows.size(); row++) {
            Portal portal = planned.get(plan.index(row));
            MergedProjection projection = mergedRows.get(row);
            int drawn = projection.translucent.size();
            for (MergedProjection.StableSection section : projection.stable) {
                drawn += (section.solid() != null ? 1 : 0) + (section.cutout() != null ? 1 : 0);
            }
            if (drawn > 0) {
                terrainDraws += drawn;
                frameTerrainDraws += drawn;
                portal.lastDrawFrame = preparedFrame;
            }
            if (projection.aperture != null && portal.lastDrawFrame == preparedFrame) {
                portal.lastCompositeFrame = preparedFrame;
            }
            if (projection.depth == 0 && projection.aperture != null) {
                visible.add(portal);
            }
        }
        camera = rootCamera;
    }

    /** One row of a merged frame, prepared as {@link #renderTreeContent} and {@link #renderPortal} prepare a projection. */
    private MergedProjection mergedProjection(Portal portal, int row, int parentRow, int depth, RenderDimensions dimensions) {
        RenderDimensions level = new RenderDimensions(dimensions.width(), dimensions.height(), depth);
        try {
            StreamDemand demand = portal.plannedDemand;
            if (!portal.toRoot.equals(portal.plannedToRoot) && portal.parentClip != null) {
                portal.parentClip.close();
                portal.parentClip = null;
            }
            portal.toRoot.set(portal.plannedToRoot);
            portal.contentToRoot.set(demand.contentToRoot());
            portal.camera = demand.camera();
            portal.contentCamera = demand.contentCamera();
            portal.viewport = demand.viewport();
            portal.coverage = demand.coverage();
            camera = portal.contentCamera;
            stats.phase(FramePhase.CULL_ORDER);
            portal.cullFrustum = portal.viewport.frustum(camera, frameProjection, dimensions.width(), dimensions.height());
            stats.endPhase(FramePhase.CULL_ORDER);
            prepareDestination(portal, level);
            stats.phase(FramePhase.RESIDENCY);
            maintain(portal);
            stats.endPhase(FramePhase.RESIDENCY);
            stats.projection(depth, portal.stableSections.size(), portal.coverage);
            boolean shaped = portal.affine != null || portal.aperture.hasShape();
            Matrix4f apertureProjection = parentRow == ProjectionTable.NO_PARENT ? new Matrix4f(frameProjection)
                : new Matrix4f(mergedRows.get(parentRow).contentProjection);
            MergedProjection projection = new MergedProjection(row, parentRow, depth, portal.viewport, clippedProjection(portal),
                new Matrix4f(camera.viewRotationMatrix), apertureProjection, mergedApertureView(portal),
                portal.contentToRoot.determinant3x3() < 0, portal.apertureMesh, shaped, shaped ? portal.apertureFeather : 0.0f,
                portal.scene.coating(), portal.scene.geometry().mirror(), portal.environment, camera);
            ProjectionCullTable.planes(MergedProjection.cullMatrix(portal.viewport, camera, frameProjection, dimensions.width(), dimensions.height())
                .get(new float[16]), projection.cullPlanes);
            projection.cache(portal, portal.stableVersion, portal.stableSections);
            for (Section section : portal.drawSections) {
                float x = (float) ((SectionPos.x(section.key) << 4) - camera.pos.x);
                float y = (float) ((SectionPos.y(section.key) << 4) - camera.pos.y);
                float z = (float) ((SectionPos.z(section.key) << 4) - camera.pos.z);
                PortalGpuMesh mesh = section.layers.get(ChunkSectionLayer.TRANSLUCENT);
                if (mesh != null && mesh.indexCount() > 0) {
                    projection.translucent.add(new MergedProjection.SectionDraw(mesh, x, y, z));
                }
            }
            stats.phase(FramePhase.FEATURES);
            PipelineCache featurePipelines = pipelines.features(projection.reflected);
            PipelineCache previousPipelines = featurePipelines == null ? null : RenderSystem.setCurrentPipelineCache(featurePipelines);
            try {
                projection.features = merged.features(row);
                projection.features.prepare(portal.scene, camera, portal.cullFrustum);
            } finally {
                if (featurePipelines != null) {
                    RenderSystem.setCurrentPipelineCache(previousPipelines);
                }
                stats.endPhase(FramePhase.FEATURES);
            }
            portal.rendered = true;
            recovered(portal, Failure.FRAME);
            return projection;
        } catch (RuntimeException failure) {
            fail(portal, Failure.FRAME, failure);
            Matrix4f none = new Matrix4f();
            return new MergedProjection(row, parentRow, depth, new PortalViewport(0, 0, 1, 1), none, none, none, none, false, null, false, 0.0f,
                ApertureCoating.NONE, false, portal.environment, camera);
        } finally {
            camera = rootCamera;
        }
    }

    /** The model view the aperture mesh composites with, as {@link #composite} writes it from the projection's camera. */
    private static Matrix4f mergedApertureView(Portal portal) {
        CameraRenderState view = portal.camera;
        if (portal.affine == null) {
            return new Matrix4f(view.viewRotationMatrix).translate((float) (portal.scene.geometry().originX() - view.pos.x),
                (float) (portal.scene.geometry().originY() - view.pos.y), (float) (portal.scene.geometry().originZ() - view.pos.z));
        }
        return new Matrix4f(view.viewRotationMatrix).translate((float) -view.pos.x, (float) -view.pos.y, (float) -view.pos.z)
            .mul(new Matrix4f(portal.affine.meshToSource()));
    }

    private boolean renderTree(Portal portal, Matrix4d toRoot, PortalViewport parentViewport, ApertureCoverage parentCoverage,
                               RenderDimensions dimensions) {
        try {
            return renderTreeContent(portal, toRoot, parentViewport, parentCoverage, dimensions);
        } catch (RuntimeException failure) {
            fail(portal, Failure.FRAME, failure);
            return false;
        } finally {
            portal.rendering = false;
        }
    }

    private boolean renderTreeContent(Portal portal, Matrix4d toRoot, PortalViewport parentViewport, ApertureCoverage parentCoverage,
                                      RenderDimensions dimensions) {
        if (!sourceCurrent(portal.scene, frameLevel) || !portal.active || portal.scene.environment() == null || portal.rendering || portal.rendered
            || dimensions.depth() >= Math.min(recursionCeiling, PortalRenderTargets.DEPTHS)) {
            return false;
        }
        if (!portal.toRoot.equals(toRoot) && portal.parentClip != null) {
            portal.parentClip.close();
            portal.parentClip = null;
        }
        if (toRoot.equals(new Matrix4d()) && PortalStencilRenderer.instance().nested()) {
            PortalViewSelection.Camera selection = PortalStencilRenderer.instance().selectionCamera(rootCamera);
            portal.updateAffine();
            if (portal.affine == null && !PortalViewSelection.visible(PortalSurface.of(portal.geometry), selection)) {
                return false;
            }
            PortalViewport enclosing = viewport(selection.window(), dimensions.width(), dimensions.height());
            parentViewport = parentViewport == null ? enclosing : parentViewport.intersect(enclosing);
            if (parentViewport == null) {
                return false;
            }
        }
        StreamDemand demand;
        if (tableFrame) {
            if (portal.plannedDemand == null) {
                return false;
            }
            if (!portal.plannedToRoot.equals(toRoot)) {
                throw new IllegalStateException("Streamed projection " + portal.key + " was planned in another space than it draws in");
            }
            demand = portal.plannedDemand;
        } else {
            stats.phase(FramePhase.SELECT);
            demand = selectPortal(portal, rootCamera, toRoot, frameProjection, parentViewport, dimensions,
                CLIP_DEPTH, stats.counting(), parentCoverage);
            stats.endPhase(FramePhase.SELECT);
        }
        if (demand == null) {
            return false;
        }
        portal.coverage = demand.coverage();
        portal.toRoot.set(toRoot);
        portal.contentToRoot.set(demand.contentToRoot());
        portal.camera = demand.camera();
        portal.contentCamera = demand.contentCamera();
        portal.viewport = demand.viewport();
        camera = portal.contentCamera;
        boolean styled = portal.styled;
        if (styled && !surfaceDue(portal, dimensions)) {
            // meshes stay resident between captures, so the next one (or a held view's release) shows the current destination
            stats.phase(FramePhase.CULL_ORDER);
            portal.cullFrustum = portal.viewport.frustum(camera, frameProjection, dimensions.width(), dimensions.height());
            stats.endPhase(FramePhase.CULL_ORDER);
            stats.phase(FramePhase.RESIDENCY);
            maintain(portal);
            stats.endPhase(FramePhase.RESIDENCY);
            camera = portal.camera;
            portal.surfaceFrame = preparedFrame;
            portal.rendered = true;
            recovered(portal, Failure.FRAME);
            return true;
        }
        stats.phase(FramePhase.CULL_ORDER);
        portal.cullFrustum = portal.viewport.frustum(camera, frameProjection, dimensions.width(), dimensions.height());
        stats.endPhase(FramePhase.CULL_ORDER);
        portal.rendering = true;
        if (!renderPortal(portal, dimensions)) {
            return false;
        }
        if (styled) {
            captureSurface(portal);
        }
        portal.rendering = false;
        portal.rendered = true;
        recovered(portal, Failure.FRAME);
        return true;
    }

    /**
     * Whether a styled view renders and captures this frame. When it does not, only what its surface draw reads is made
     * ready: the aperture mesh and the composite block.
     */
    private boolean surfaceDue(Portal portal, RenderDimensions dimensions) {
        if (portal.surface == null) {
            portal.surface = new StyleSurface();
        }
        portal.surface.follow(portal.scene.style(), portal.geometry, pipelines.colorFormat(), frameWidth, frameHeight);
        if (portal.surface.due(preparedFrame, styleNanos, Minecraft.getInstance().isPaused())) {
            return true;
        }
        if (portal.compositeUniform == null) {
            portal.compositeUniform = compositeUniform(new PortalViewport(0, 0,
                portal.scene.geometry().parentPortalKey() == 0 ? frameWidth : dimensions.width(),
                portal.scene.geometry().parentPortalKey() == 0 ? frameHeight : dimensions.height()));
        }
        if (!portal.apertureReady) {
            portal.apertureMesh = apertureMesh(portal);
            portal.apertureReady = true;
        }
        return false;
    }

    /** Resolves the view just rendered into the portal's surface, through the camera its aperture composites with. */
    private void captureSurface(Portal portal) {
        CameraRenderState view = portal.camera;
        ApertureDescriptor geometry = portal.scene.geometry();
        Matrix4f apertureToClip = new Matrix4f(frameProjection).mul(view.viewRotationMatrix).translate((float) (geometry.originX() - view.pos.x),
            (float) (geometry.originY() - view.pos.y), (float) (geometry.originZ() - view.pos.z));
        stats.phase(FramePhase.PASS_ENCODE);
        portal.surface.capture(pipelines, portal.target, apertureToClip, portal.viewport, layerMesh, preparedFrame, styleNanos);
        stats.endPhase(FramePhase.PASS_ENCODE);
        stats.capture();
        portal.surfaceFrame = preparedFrame;
    }

    private boolean surfaceDrawn(Portal portal) {
        return portal.surfaceFrame == preparedFrame && portal.surface != null;
    }

    static Matrix4d contentSpace(Matrix4d toRoot, ApertureDescriptor geometry, float scale) {
        Matrix4d content = new Matrix4d(toRoot);
        if (scale == 1.0F) {
            return content;
        }
        Vec3d center = scaleCenter(geometry);
        Frame frame = geometry.frame();
        return content.mul(PortalProjection.matrix(Similarity.between(frame, center, frame, center, scale)));
    }

    static Vec3d scaleCenter(ApertureDescriptor geometry) {
        Frame canonical = Frame.canonical(geometry.facingDirection());
        double[] center = {geometry.originX(), geometry.originY(), geometry.originZ()};
        center[canonical.getRight().axisIndex()] += geometry.apertureWidth() / 2.0D;
        center[canonical.getUp().axisIndex()] += geometry.apertureHeight() / 2.0D;
        center[geometry.facingDirection().axisIndex()] = geometry.planeCoordinate();
        return new Vec3d(center[0], center[1], center[2]);
    }

    private static Matrix4d contentSpace(Portal portal, Matrix4d toRoot) {
        if (portal.affine != null) {
            return affineContentSpace(toRoot, portal.affine.sample(), portal.scene.environment());
        }
        return contentSpace(toRoot, portal.scene.geometry(), portal.scene.environment().scale());
    }

    static Matrix4d affineContentSpace(Matrix4d toRoot, ViewStreamMessage.PortalAffine sample, EnvironmentState environment) {
        return new Matrix4d(toRoot).mul(PortalProjection.matrix(sample.sourceToDestination()).invert())
            .mul(PortalProjection.destinationToSource(environment.transform()).invert());
    }

    static CameraRenderState transformedCamera(CameraRenderState rootCamera, Matrix4d toRoot, Matrix4f projection) {
        if (toRoot.equals(new Matrix4d())) {
            return rootCamera;
        }
        Vector3d position = new Matrix4d(toRoot).invert().transformPosition(new Vector3d(rootCamera.pos.x, rootCamera.pos.y, rootCamera.pos.z));
        CameraRenderState result = new CameraRenderState();
        result.pos = new Vec3(position.x, position.y, position.z);
        result.blockPos = BlockPos.containing(result.pos);
        result.viewRotationMatrix = new Matrix4f(rootCamera.viewRotationMatrix).mul(new Matrix4f(toRoot).m30(0).m31(0).m32(0));
        Matrix4f billboardView = new Matrix4f(result.viewRotationMatrix);
        if (billboardView.determinant3x3() < 0) {
            billboardView.m00(-billboardView.m00()).m10(-billboardView.m10()).m20(-billboardView.m20());
        }
        result.orientation = new Quaternionf().setFromUnnormalized(billboardView.invert());
        result.projectionMatrix = projection;
        result.cullFrustum = new Frustum(result.viewRotationMatrix, projection);
        result.cullFrustum.prepare(position.x, position.y, position.z);
        result.cameraEntityPartialTicks = rootCamera.cameraEntityPartialTicks;
        result.fogData = rootCamera.fogData;
        result.fogType = rootCamera.fogType;
        result.entityRenderState = rootCamera.entityRenderState;
        result.depthFar = rootCamera.depthFar;
        result.initialized = true;
        result.isFirstPerson = rootCamera.isFirstPerson;
        result.hudFov = rootCamera.hudFov;
        return result;
    }

    private void composite(Portal portal, Portal parent, RenderPass pass) {
        boolean surface = surfaceDrawn(portal);
        if (portal.target == null && !surface || portal.apertureMesh == null) {
            return;
        }
        camera = portal.camera;
        boolean shaped = portal.affine != null || portal.aperture.hasShape();
        if (tableFrame) {
            compositeFromTable(portal, shaped, pass);
            return;
        }
        pass.setPipeline(surface ? pipelines.surface(shaped, pass) : shaped ? pipelines.compositeShape(pass) : pipelines.composite(pass));
        RenderSystem.bindDefaultUniforms(pass);
        GpuBufferSlice transform = portal.affine == null
            ? transform(portal.scene.geometry().originX(), portal.scene.geometry().originY(), portal.scene.geometry().originZ())
            : RenderSystem.getDynamicUniforms().writeTransform(affineApertureView(portal));
        pass.setUniform("DynamicTransforms", transform);
        GpuBuffer clip = portal.compositeUniform;
        if (parent != null) {
            if (portal.parentClip != null && (portal.parentClipGeometry != parent.scene.geometry()
                || portal.parentClipAffine != parent.scene.affine()
                || !portal.parentClipToRoot.equals(parent.toRoot)
                || portal.parentClipWidth != parent.target.width || portal.parentClipHeight != parent.target.height)) {
                portal.parentClip.close();
                portal.parentClip = null;
            }
            if (portal.parentClip == null) {
                portal.parentClipGeometry = parent.scene.geometry();
                portal.parentClipAffine = parent.scene.affine();
                portal.parentClipToRoot.set(parent.toRoot);
                portal.parentClipWidth = parent.target.width;
                portal.parentClipHeight = parent.target.height;
                portal.parentClip = uniform(parentClipPlane(portal, parent, parent.toRoot, portal.toRoot),
                    new PortalViewport(0, 0, parent.target.width, parent.target.height), StreamedShading.SHADE_VANILLA, 1.0f);
            }
            clip = portal.parentClip;
        }
        pass.setUniform("Portal", clip);
        if (surface) {
            portal.surface.bind(pass);
            stats.surfaceDraw();
        } else {
            pass.setUniform("Sampler0", portal.target.getColorTextureView(), sampler());
        }
        portal.apertureMesh.draw(pass);
        if (portal.lastDrawFrame == preparedFrame) {
            portal.lastCompositeFrame = preparedFrame;
        }
        ApertureCoating coating = portal.scene.coating();
        boolean mirror = portal.scene.geometry().mirror();
        if (!coating.isNone(mirror)) {
            pass.setPipeline(pipelines.coating(shaped, pass));
            RenderSystem.bindDefaultUniforms(pass);
            pass.setUniform("DynamicTransforms", transform);
            pass.setUniform("Portal", clip);
            pass.setUniform("Coating", CoatingUniforms.buffer(coating, mirror));
            portal.apertureMesh.draw(pass);
        }
        if (shaped && portal.apertureFeather > 0.0F) {
            pass.setPipeline(pipelines.feather(pass));
            RenderSystem.bindDefaultUniforms(pass);
            pass.setUniform("DynamicTransforms", transform);
            pass.setUniform("Portal", clip);
            pass.setUniform("Feather", featherUniform(portal));
            portal.apertureMesh.draw(pass);
        }
    }

    /** The parent aperture's plane in the space of the child's aperture mesh, positive on the parent eye's side. */
    private static Vector4f parentClipPlane(Portal portal, Portal parent, Matrix4d parentToRoot, Matrix4d childToRoot) {
        AperturePolygon.Plane plane = parent.sourcePlane();
        float side = parent.scene.geometry().frontSide() ? 1 : -1;
        Matrix4d childToParent = new Matrix4d(parentToRoot).invert().mul(childToRoot);
        if (portal.affine != null) {
            childToParent.mul(portal.affine.meshToSource());
        }
        Vector4d transformed = childToParent.transpose().transform(new Vector4d(plane.x(), plane.y(), plane.z(), plane.offset()));
        double offset = portal.affine == null ? transformed.w + transformed.x * portal.scene.geometry().originX()
            + transformed.y * portal.scene.geometry().originY() + transformed.z * portal.scene.geometry().originZ() : transformed.w;
        return new Vector4f(side * (float) transformed.x, side * (float) transformed.y, side * (float) transformed.z, side * (float) offset);
    }

    /** The aperture composite and edge feather of a table frame: both read the projection's row. */
    private void compositeFromTable(Portal portal, boolean shaped, RenderPass pass) {
        pass.setPipeline(pipelines.tableComposite(shaped, pass));
        RenderSystem.bindDefaultUniforms(pass);
        GpuBufferSlice transform = portal.affine == null
            ? transform(portal.scene.geometry().originX(), portal.scene.geometry().originY(), portal.scene.geometry().originZ())
            : RenderSystem.getDynamicUniforms().writeTransform(affineApertureView(portal));
        pass.setUniform("DynamicTransforms", transform);
        table.bind(pass, portal.tableRow);
        pass.setUniform("Sampler0", portal.target.getColorTextureView(), sampler());
        portal.apertureMesh.draw(pass);
        if (portal.lastDrawFrame == preparedFrame) {
            portal.lastCompositeFrame = preparedFrame;
        }
        ApertureCoating coating = portal.scene.coating();
        boolean mirror = portal.scene.geometry().mirror();
        if (!coating.isNone(mirror)) {
            pass.setPipeline(pipelines.tableCoating(shaped, pass));
            RenderSystem.bindDefaultUniforms(pass);
            pass.setUniform("DynamicTransforms", transform);
            table.bind(pass, portal.tableRow);
            pass.setUniform("Coating", CoatingUniforms.buffer(coating, mirror));
            portal.apertureMesh.draw(pass);
        }
        if (shaped && portal.apertureFeather > 0.0F) {
            pass.setPipeline(pipelines.tableFeather(pass));
            RenderSystem.bindDefaultUniforms(pass);
            pass.setUniform("DynamicTransforms", transform);
            table.bind(pass, portal.tableRow);
            portal.apertureMesh.draw(pass);
        }
    }

    private static GpuBuffer featherUniform(Portal portal) {
        EnvironmentState.Color color = portal.scene.environment().fog().color();
        if (portal.featherUniform != null && color.equals(portal.featherColor) && portal.featherWidth == portal.apertureFeather) {
            return portal.featherUniform;
        }
        if (portal.featherUniform != null) {
            portal.featherUniform.close();
        }
        ByteBuffer data = MemoryUtil.memAlloc(32);
        try {
            data.putFloat(color.red()).putFloat(color.green()).putFloat(color.blue()).putFloat(1.0f);
            data.putFloat(portal.apertureFeather).putFloat(0.0f).putFloat(0.0f).putFloat(0.0f).flip();
            portal.featherUniform = RenderSystem.getDevice().createBuffer(() -> "Portal edge feather", GpuBuffer.USAGE_UNIFORM, data);
        } finally {
            MemoryUtil.memFree(data);
        }
        portal.featherColor = color;
        portal.featherWidth = portal.apertureFeather;
        return portal.featherUniform;
    }

    private void maintain(Portal portal) {
        int cameraSectionX = camera.blockPos.getX() >> 4;
        int cameraSectionY = camera.blockPos.getY() >> 4;
        int cameraSectionZ = camera.blockPos.getZ() >> 4;
        long cameraSection = SectionPos.asLong(cameraSectionX, cameraSectionY, cameraSectionZ);
        if (portal.cameraSection != cameraSection) {
            portal.evicted.clear();
            portal.cameraSection = cameraSection;
        }
        for (LongIterator iterator = portal.scene.sectionKeys().iterator(); iterator.hasNext();) {
            long key = iterator.nextLong();
            if (!portal.sections.containsKey(key) && !portal.building.contains(key) && !portal.evicted.contains(key)) {
                portal.dirty.add(key);
            }
        }
        LongIterator existing = portal.sections.keySet().iterator();
        while (existing.hasNext()) {
            long key = existing.nextLong();
            if (portal.scene.revision(key) < 0 && !portal.scene.refreshing(key)) {
                closeSection(portal.sections.get(key));
                existing.remove();
                portal.orderDirty = true;
                portal.sectionsVersion++;
            }
        }
        if (selectNextSection(portal)) {
            buildDemand.add(portal);
        }
    }

    /**
     * Scans the dirty sections once for up to {@link #BUILD_SLOTS} rebuilds in queue order and the {@link #BUILD_SLOTS}
     * nearest first builds, so a frame can fill every slot without rescanning.
     */
    private boolean selectNextSection(Portal portal) {
        LongArrayList resident = portal.residentQueue;
        LongArrayList initial = portal.initialQueue;
        resident.clear();
        initial.clear();
        portal.residentTruncated = false;
        portal.initialTruncated = false;
        for (LongIterator iterator = portal.dirty.iterator(); iterator.hasNext();) {
            long key = iterator.nextLong();
            if (portal.scene.revision(key) < 0) {
                if (!portal.scene.refreshing(key)) {
                    iterator.remove();
                }
            } else if (!portal.building.contains(key) && visibleSection(portal, key)) {
                if (!portal.sections.containsKey(key)) {
                    portal.initialTruncated |= queueNearest(initial, key, distance(key));
                } else if (resident.size() < BUILD_SLOTS) {
                    resident.add(key);
                } else {
                    portal.residentTruncated = true;
                }
            }
        }
        return pickNextSection(portal);
    }

    /** Inserts a first build into the queue kept nearest first; true when the full queue dropped a candidate. */
    private boolean queueNearest(LongArrayList queue, long key, double distance) {
        boolean full = queue.size() == BUILD_SLOTS;
        if (full) {
            if (distance >= candidateDistances[BUILD_SLOTS - 1]) {
                return true;
            }
            queue.removeLong(BUILD_SLOTS - 1);
        }
        int index = queue.size();
        while (index > 0 && candidateDistances[index - 1] > distance) {
            candidateDistances[index] = candidateDistances[index - 1];
            index--;
        }
        candidateDistances[index] = distance;
        queue.add(index, key);
        return full;
    }

    private boolean pickNextSection(Portal portal) {
        portal.hasResidentBuild = !portal.residentQueue.isEmpty();
        portal.residentSection = portal.hasResidentBuild ? portal.residentQueue.getLong(0) : 0L;
        portal.hasInitialBuild = !portal.initialQueue.isEmpty();
        portal.initialSection = portal.hasInitialBuild ? portal.initialQueue.getLong(0) : 0L;
        if (portal.hasResidentBuild && (!portal.hasInitialBuild || residentBuilds < 3)) {
            portal.nextSection = portal.residentSection;
            return true;
        }
        if (!portal.hasInitialBuild) {
            return false;
        }
        portal.nextSection = portal.initialSection;
        return true;
    }

    /** Moves past the sections scheduled since the last scan, scanning again once a queue that was cut short runs dry. */
    private void advanceSelection(Portal portal) {
        if (pruneQueue(portal, portal.residentQueue, true) && portal.residentTruncated
            || pruneQueue(portal, portal.initialQueue, false) && portal.initialTruncated) {
            selectNextSection(portal);
        } else {
            pickNextSection(portal);
        }
    }

    private static boolean pruneQueue(Portal portal, LongArrayList queue, boolean resident) {
        for (int index = queue.size() - 1; index >= 0; index--) {
            long key = queue.getLong(index);
            if (!portal.dirty.contains(key) || portal.building.contains(key) || portal.sections.containsKey(key) != resident) {
                queue.removeLong(index);
            }
        }
        return queue.isEmpty();
    }

    private void dispatchBuilds() {
        long started = System.nanoTime();
        try {
            dispatchBuilds(started + buildBudgetNanos);
        } finally {
            spendBuildBudget(started);
        }
    }

    private void dispatchBuilds(long deadline) {
        CameraRenderState previous = camera;
        try {
            while (System.nanoTime() < deadline) {
                boolean canCompile = pendingBuilds < BUILD_SLOTS;
                boolean resident = residentBuilds < 3;
                Portal portal = nextBuildPortal(resident, canCompile, deadline);
                if (portal == null) {
                    resident = !resident;
                    portal = nextBuildPortal(resident, canCompile, deadline);
                }
                if (portal == null) {
                    return;
                }
                camera = portal.contentCamera;
                portal.nextSection = resident ? portal.residentSection : portal.initialSection;
                try {
                    schedule(portal, portal.nextSection);
                    if (portal.nextSection == portal.contentFailureSection) {
                        recovered(portal, Failure.CONTENT);
                    }
                } catch (RuntimeException failure) {
                    portal.contentFailureSection = portal.nextSection;
                    fail(portal, Failure.CONTENT, failure);
                    continue;
                }
                if (pendingBuilds < BUILD_SLOTS) {
                    advanceSelection(portal);
                }
            }
        } finally {
            camera = previous;
        }
    }

    private Portal nextBuildPortal(boolean resident, boolean canCompile, long deadline) {
        int start = 0;
        for (int index = 0; index < buildDemand.size(); index++) {
            if (buildDemand.get(index).key == lastBuildPortal) {
                start = index + 1;
                break;
            }
        }
        for (int checked = 0; checked < buildDemand.size(); checked++) {
            Portal portal = buildDemand.get((start + checked) % buildDemand.size());
            if (portal.active && (resident ? portal.hasResidentBuild : portal.hasInitialBuild)
                && (canCompile || selectCheapSection(portal, resident, deadline))) {
                return portal;
            }
        }
        return null;
    }

    private boolean selectCheapSection(Portal portal, boolean resident, long deadline) {
        for (LongIterator iterator = portal.dirty.iterator(); iterator.hasNext();) {
            if (System.nanoTime() >= deadline) {
                return false;
            }
            long key = iterator.nextLong();
            if (portal.scene.revision(key) < 0 || portal.building.contains(key)
                || portal.sections.containsKey(key) != resident || !visibleSection(portal, key)) {
                continue;
            }
            if (portal.scene.empty(key) || reusableMesh(portal, key)) {
                if (resident) {
                    portal.residentSection = key;
                } else {
                    portal.initialSection = key;
                }
                return true;
            }
        }
        return false;
    }

    private boolean reusableMesh(Portal portal, long key) {
        Section cached = cachedMesh(portal, key);
        return cached != null && portal.scene.matchesMeshIdentity(key, cached.identity);
    }

    private Section cachedMesh(Portal portal, long key) {
        if (retainedMeshes.isEmpty()) {
            return null;
        }
        PortalScene.MeshIdentity context = portal.scene.meshContext();
        return context == null ? null : retainedMeshes.get(new RetainedMeshKey(context, key, portal.materials));
    }

    private void schedule(Portal portal, long key) {
        Minecraft minecraft = Minecraft.getInstance();
        if (portal.scene.empty(key)) {
            portal.dirty.remove(key);
            Section previous = portal.sections.put(key, new Section(key, portal.scene.revision(key)));
            if (previous != null) {
                closeSection(previous);
            }
            portal.orderDirty = true;
            portal.sectionsVersion++;
            residentBuilds = previous == null ? 0 : Math.min(3, residentBuilds + 1);
            lastBuildPortal = portal.key;
            return;
        }
        if (reuseMesh(portal, key)) {
            return;
        }
        BlockAndTintGetter world = portal.scene.world(key);
        PortalScene.MeshIdentity identity = world instanceof ClientMeshWorld snapshot
            ? snapshot.meshIdentity() : portal.scene.meshIdentity(key);
        BlockStateModelSet blockModels = models;
        FluidStateModelSet fluidModels = minecraft.getModelManager().getFluidStateModelSet();
        BlockColors colors = minecraft.getBlockColors();
        long revision = portal.scene.revision(key);
        int generation = portal.generation;
        boolean smoothLighting = ambientOcclusion;
        PortalTerrainMaterials materials = portal.materials;
        portal.dirty.remove(key);
        portal.building.add(key);
        pendingBuilds++;
        residentBuilds = portal.sections.containsKey(key) ? Math.min(3, residentBuilds + 1) : 0;
        lastBuildPortal = portal.key;
        CompletableFuture.supplyAsync(() -> PortalSectionMesh.compile(key, world, blockModels, fluidModels, colors, smoothLighting,
            materials), compiler)
            .whenComplete((mesh, failure) -> meshCompletions.add(new MeshCompletion(portal, key, revision, generation, identity, mesh, failure)));
    }

    private void finish(Portal portal, long key, long revision, int generation, PortalScene.MeshIdentity identity, PortalSectionMesh mesh, Throwable failure) {
        pendingBuilds--;
        portal.building.remove(key);
        long currentRevision = portal.scene.revision(key);
        Section displayed = portal.sections.get(key);
        if (!portal.active || portal.generation != generation || currentRevision < 0
            || displayed != null && displayed.revision > revision) {
            if (mesh != null) {
                mesh.close();
            }
            return;
        }
        if (currentRevision != revision) {
            portal.dirty.add(key);
        }
        if (failure != null) {
            if (portal.dirty.contains(key)) {
                if (mesh != null) {
                    mesh.close();
                }
                return;
            }
            Throwable cause = failure.getCause() == null ? failure : failure.getCause();
            if (cause instanceof Error error) {
                throw error;
            }
            fail(portal, Failure.SECTION, failure);
            return;
        }
        try (mesh) {
            Section section = new Section(key, revision);
            Section previous = portal.sections.put(key, section);
            portal.orderDirty = true;
            portal.sectionsVersion++;
            if (previous != null) {
                closeSection(previous);
            }
            for (Map.Entry<ChunkSectionLayer, MeshData> entry : mesh.meshes().entrySet()) {
                PortalGpuMesh uploaded = new PortalGpuMesh(entry.getValue(), entry.getKey() == ChunkSectionLayer.TRANSLUCENT ? mesh.translucentSort() : null);
                section.layers.put(entry.getKey(), uploaded);
                gpuBytes += uploaded.bytes();
            }
            if (currentRevision == revision && !portal.dirty.contains(key)) {
                section.identity = identity;
            }
            trim();
            recovered(portal, Failure.SECTION);
        } catch (RuntimeException uploadFailure) {
            fail(portal, Failure.SECTION, uploadFailure);
        }
    }

    private void trim() {
        while (gpuBytes > MAX_GPU_BYTES) {
            if (!retainedMeshes.isEmpty()) {
                evictRetainedMesh();
                continue;
            }
            Portal owner = null;
            Section farthest = null;
            double distance = -1.0;
            for (Portal portal : portals.values()) {
                for (Section section : portal.sections.values()) {
                    CameraRenderState current = camera;
                    camera = portal.contentCamera == null ? rootCamera : portal.contentCamera;
                    double candidate = distance(section.key);
                    camera = current;
                    if (candidate > distance) {
                        owner = portal;
                        farthest = section;
                        distance = candidate;
                    }
                }
            }
            if (owner == null) {
                return;
            }
            owner.sections.remove(farthest.key);
            owner.orderDirty = true;
            owner.sectionsVersion++;
            owner.evicted.add(farthest.key);
            closeSection(farthest);
        }
    }

    private boolean renderPortal(Portal portal, RenderDimensions dimensions) {
        prepareDestination(portal, dimensions);
        stats.phase(FramePhase.RESIDENCY);
        maintain(portal);
        stats.endPhase(FramePhase.RESIDENCY);
        if (shadedMaterials != null) {
            if (!drawingShaded && streamedGeometry(portal)) {
                shaded.add(portal);
            }
            return true;
        }
        stats.projection(dimensions.depth(), portal.drawSections.size(), portal.coverage);
        GpuBufferSlice previousProjection = RenderSystem.getProjectionMatrixBuffer();
        GpuBufferSlice previousFog = RenderSystem.getShaderFog();
        ProjectionType projectionType = RenderSystem.getProjectionType();
        boolean reflected = portal.contentCamera.viewRotationMatrix.determinant3x3() < 0;
        stats.phase(FramePhase.FEATURES);
        PipelineCache featurePipelines = pipelines.features(reflected);
        PipelineCache previousPipelines = featurePipelines == null ? null : RenderSystem.setCurrentPipelineCache(featurePipelines);
        PortalFeatureRenderer features = targets.features(dimensions.depth());
        stats.endPhase(FramePhase.FEATURES);
        try (PortalLightmapScope lightmap = new PortalLightmapScope(portal.environment.lightmap())) {
            stats.phase(FramePhase.FEATURES);
            features.prepare(portal.scene, camera, portal.cullFrustum);
            stats.endPhase(FramePhase.FEATURES);
            stats.phase(FramePhase.PASS_ENCODE);
            clearDestinationSky(portal, dimensions, projectionType);
            stats.endPhase(FramePhase.PASS_ENCODE);
            stats.phase(FramePhase.UNIFORM_PACK);
            Matrix4f clippedProjection = clippedProjection(portal);
            RenderSystem.setProjectionMatrix(targets.projection(dimensions.depth()).getBuffer(clippedProjection), projectionType);
            RenderSystem.setShaderFog(portal.environment.fogBuffer());
            stats.endPhase(FramePhase.UNIFORM_PACK);
            stats.phase(FramePhase.PASS_ENCODE);
            drawDestinationSolid(portal, features);
            stats.endPhase(FramePhase.PASS_ENCODE);
            drawNestedDestinations(portal, dimensions, featurePipelines, previousPipelines);
            stats.phase(FramePhase.UNIFORM_PACK);
            RenderSystem.setProjectionMatrix(targets.projection(dimensions.depth()).getBuffer(clippedProjection), projectionType);
            RenderSystem.setShaderFog(portal.environment.fogBuffer());
            stats.endPhase(FramePhase.UNIFORM_PACK);
            stats.phase(FramePhase.PASS_ENCODE);
            drawDestinationTranslucent(portal, features);
            stats.endPhase(FramePhase.PASS_ENCODE);
        } finally {
            clearTerrainTransforms(portal);
            try {
                stats.phase(FramePhase.FEATURES);
                features.closeFrame();
                stats.endPhase(FramePhase.FEATURES);
                stats.phase(FramePhase.ENVIRONMENT);
                portal.environment.endFrame();
                stats.endPhase(FramePhase.ENVIRONMENT);
            } finally {
                if (featurePipelines != null) {
                    RenderSystem.setCurrentPipelineCache(previousPipelines);
                }
                RenderSystem.setProjectionMatrix(previousProjection, projectionType);
                RenderSystem.setShaderFog(previousFog);
                camera = portal.camera;
            }
        }
        return true;
    }

    public List<IrisMeshCamera> streamedCameras(int parentKey, ClientLevel home, int depth, int ceiling, Set<Integer> nativeChildren,
                                              StreamSelection selection) {
        Portal parent = portals.get(parentKey);
        if (parent == null || !sourceCurrent(parent.scene, home) || pipelines == null
            || selection.camera().view() == null || selection.camera().projection() == null) {
            return List.of();
        }
        CameraRenderState root = new CameraRenderState();
        root.pos = new Vec3(selection.camera().eye().x(), selection.camera().eye().y(), selection.camera().eye().z());
        root.viewRotationMatrix = new Matrix4f(selection.camera().view());
        root.cullFrustum = selection.camera().frustum();
        Matrix4f projection = new Matrix4f(selection.camera().projection());
        PortalViewSelection.Window window = selection.camera().window();
        PortalViewport enclosing = viewport(window, selection.width(), selection.height());
        if (enclosing == null) {
            return List.of();
        }
        List<IrisMeshCamera> cameras = new ArrayList<>();
        collectStreamedCameras(parentKey, home, depth, ceiling, nativeChildren, root, new Matrix4d(), projection,
            enclosing, selection, cameras);
        return cameras;
    }

    private void collectStreamedCameras(int parentKey, ClientLevel home, int depth, int ceiling, Set<Integer> nativeChildren,
                                       CameraRenderState root, Matrix4d toRoot, Matrix4f projection, PortalViewport parentViewport,
                                       StreamSelection selection, List<IrisMeshCamera> cameras) {
        BooleanSupplier clipDepth = selection.camera()::zeroToOne;
        for (Portal portal : portals.values()) {
            if (!streamedChild(portal.scene.geometry(), parentKey, depth, ceiling, nativeChildren.contains(portal.key))
                || !portal.active || !sourceCurrent(portal.scene, home) || portal.scene.environment() == null || !streamedGeometry(portal)) {
                continue;
            }
            portal.updateAffine();
            if (toRoot.equals(new Matrix4d()) && selection.camera().exit() != null
                && portal.affine == null && !PortalViewSelection.visible(PortalSurface.of(portal.geometry), selection.camera())) {
                continue;
            }
            RenderDimensions dimensions = new RenderDimensions(selection.width(), selection.height(), depth);
            StreamDemand demand = selectPortal(portal, root, toRoot, projection, parentViewport, dimensions, clipDepth, false, null);
            if (demand == null) {
                continue;
            }
            cameras.add(meshCamera(portal));
            collectStreamedCameras(portal.key, home, depth + 1, branchCeiling(ceiling, depth, portal.scene.geometry().recursionDepth()),
                Set.of(), root, new Matrix4d(demand.contentToRoot()).mul(PortalProjection.destinationToSource(portal.scene.environment().transform())),
                projection, demand.viewport(), selection, cameras);
        }
    }

    private static PortalViewport viewport(PortalViewSelection.Window window, int width, int height) {
        int left = Math.clamp((int) Math.floor((window.minX() + 1.0D) * width * 0.5D), 0, width);
        int bottom = Math.clamp((int) Math.floor((window.minY() + 1.0D) * height * 0.5D), 0, height);
        int right = Math.clamp((int) Math.ceil((window.maxX() + 1.0D) * width * 0.5D), 0, width);
        int top = Math.clamp((int) Math.ceil((window.maxY() + 1.0D) * height * 0.5D), 0, height);
        return right > left && top > bottom ? new PortalViewport(left, bottom, right - left, top - bottom) : null;
    }

    /**
     * The projection's cameras and viewport, or null when it is not visible. While {@code measure} is set it also carries
     * the projection's screen coverage, seen through {@code parentCoverage} when that is not null.
     */
    private static StreamDemand selectPortal(Portal portal, CameraRenderState root, Matrix4d toRoot, Matrix4f projection,
                                            PortalViewport parentViewport, RenderDimensions dimensions, BooleanSupplier clipDepth,
                                            boolean measure, ApertureCoverage parentCoverage) {
        portal.updateAffine();
        Matrix4d contentToRoot = contentSpace(portal, toRoot);
        CameraRenderState camera = transformedCamera(root, toRoot, projection);
        CameraRenderState contentCamera = contentToRoot.equals(toRoot) ? camera : transformedCamera(root, contentToRoot, projection);
        Vec3d eye = new Vec3d(camera.pos.x, camera.pos.y, camera.pos.z);
        double eyeDistance = portal.sourcePlane().signedDistance(eye);
        if ((portal.geometry.frontSide() ? eyeDistance <= 0.0D : eyeDistance >= 0.0D) || !visiblePortal(portal, eye, camera)) {
            return null;
        }
        Matrix4d viewProjection = new Matrix4d(projection).mul(new Matrix4d(camera.viewRotationMatrix))
            .translate(-camera.pos.x, -camera.pos.y, -camera.pos.z);
        Matrix4d apertureTransform = portal.affine == null ? viewProjection : new Matrix4d(viewProjection).mul(portal.affine.meshToSource());
        boolean zeroToOne = clipDepth.getAsBoolean();
        PortalViewport viewport = PortalViewport.coverage(portal.renderAperture(), apertureTransform, dimensions.width(), dimensions.height(),
            zeroToOne);
        if (viewport != null && parentViewport != null) {
            viewport = viewport.intersect(parentViewport);
        }
        if (viewport == null) {
            return null;
        }
        ApertureCoverage coverage = null;
        if (measure) {
            double[] matrix = apertureTransform.get(new double[16]);
            AperturePolygon.ClipDepth depth = PortalLayerMath.coverageDepth(matrix, zeroToOne);
            int subdivisions = shapeSubdivisions(portal);
            coverage = parentCoverage == null ? ApertureCoverage.of(portal.renderAperture(), subdivisions, matrix, depth)
                : parentCoverage.through(portal.renderAperture(), subdivisions, matrix, depth);
        }
        return new StreamDemand(camera, contentCamera, contentToRoot, viewport, coverage);
    }

    public record StreamSelection(PortalViewSelection.Camera camera, int width, int height) {
    }

    private record StreamDemand(CameraRenderState camera, CameraRenderState contentCamera, Matrix4d contentToRoot, PortalViewport viewport,
                                ApertureCoverage coverage) {
    }

    private IrisMeshCamera meshCamera(Portal portal) {
        List<ApertureDescriptor> traversal = new ArrayList<>();
        Portal ancestor = portal;
        while (ancestor != null) {
            if (traversal.size() >= portals.size()) {
                throw new IllegalStateException("A streamed camera has a cyclic aperture traversal");
            }
            traversal.addFirst(ancestor.scene.geometry());
            ancestor = portals.get(ancestor.scene.geometry().parentPortalKey());
        }
        ClientLevel source = portal.scene.sourceLevel();
        if (source == null) {
            source = frameLevel == null ? activeLevel() : frameLevel;
        }
        return IrisMeshCamera.of(traversal, source.dimension().identifier().toString(), portal.scene.environment());
    }

    private void drawShaded(Portal portal, PortalShaderCamera shaderCamera, RenderDimensions dimensions) {
        camera = portal.contentCamera;
        GpuBufferSlice previousProjection = RenderSystem.getProjectionMatrixBuffer();
        GpuBufferSlice previousFog = RenderSystem.getShaderFog();
        ProjectionType projectionType = RenderSystem.getProjectionType();
        boolean reflected = portal.contentCamera.viewRotationMatrix.determinant3x3() < 0;
        PipelineCache featurePipelines = pipelines.features(reflected);
        PipelineCache previousPipelines = featurePipelines == null ? null : RenderSystem.setCurrentPipelineCache(featurePipelines);
        PortalFeatureRenderer features = targets.features(dimensions.depth());
        IrisMeshFrame.View view = new IrisMeshFrame.View(meshCamera(portal), shaderCamera.getViewRotationMatrix(new Matrix4f()), frameProjection,
            portal.environment.fogData().color, PortalProjection.clipDistance(frameProjection, camera.viewRotationMatrix, cameraPlane(portal)),
            rootCamera.cameraEntityPartialTicks);
        try (PortalTextureScope textures = new PortalTextureScope();
             PortalFramebufferScope framebuffer = PortalFramebufferScope.capture();
             PortalLightmapScope lightmap = new PortalLightmapScope(portal.environment.lightmap());
             IrisMeshFrame frame = IrisMeshFrame.open(view)) {
            RenderSystem.setProjectionMatrix(targets.projection(dimensions.depth()).getBuffer(frameProjection), projectionType);
            RenderSystem.setShaderFog(portal.environment.fogBuffer());
            frame.sky(() -> portal.environment.renderSky(portal.scene.fullWorld() ? targets.travelSky(portal.key) : targets.sky(dimensions.depth()), portal.target));
            frame.content(camera.viewRotationMatrix);
            features.prepare(portal.scene, camera, portal.cullFrustum);
            try (RenderPass pass = shadedPass()) {
                drawShadedTerrain(portal, frame, ChunkSectionLayer.SOLID, pass, reflected);
                drawShadedTerrain(portal, frame, ChunkSectionLayer.CUTOUT, pass, reflected);
                features.executeSolid(pass);
            }
            frame.translucents();
            try (RenderPass pass = shadedPass()) {
                drawShadedTerrain(portal, frame, ChunkSectionLayer.TRANSLUCENT, pass, reflected);
                features.executeTranslucent(pass);
                portal.environment.renderClouds(pass);
            }
        } finally {
            clearTerrainTransforms(portal);
            try {
                features.closeFrame();
                portal.environment.endFrame();
            } finally {
                if (featurePipelines != null) {
                    RenderSystem.setCurrentPipelineCache(previousPipelines);
                }
                RenderSystem.setProjectionMatrix(previousProjection, projectionType);
                RenderSystem.setShaderFog(previousFog);
                camera = portal.camera;
            }
        }
    }

    private void drawShadedTerrain(Portal portal, IrisMeshFrame frame, ChunkSectionLayer layer, RenderPass pass, boolean reflected) {
        CompiledRenderPipeline pipeline = frame.terrain(layer, reflected);
        try {
            if (pipeline == null) {
                return;
            }
            pass.setPipeline(pipeline);
            RenderSystem.bindDefaultUniforms(pass);
            pass.setUniform("Sampler0", Minecraft.getInstance().getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).textureView(),
                IrisMeshFrame.terrainSampler(anisotropy));
            pass.setUniform("Sampler2", portal.environment.lightmap(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
            for (Section section : portal.drawSections) {
                PortalGpuMesh mesh = section.layers.get(layer);
                if (mesh == null) {
                    continue;
                }
                if (section.transform == null) {
                    section.transform = RenderSystem.getDynamicUniforms().writeTransform(shaderTerrainTransform(camera, section.key));
                }
                pass.setUniform("DynamicTransforms", section.transform);
                mesh.draw(pass);
                terrainDraws++;
                frameTerrainDraws++;
                portal.lastDrawFrame = preparedFrame;
            }
        } finally {
            frame.endTerrain();
        }
    }

    private static RenderPass shadedPass() {
        RenderTarget main = ClientRenderAccess.mainTarget(Minecraft.getInstance());
        return PortalPasses.open(() -> "Wormholes shaded destination", main.getColorTextureView(),
            Optional.empty(), main.getDepthTextureView(), OptionalDouble.empty());
    }

    private Matrix4f apertureView(Portal portal) {
        if (portal.affine != null) {
            return new Matrix4f(rootCamera.viewRotationMatrix).translate((float) -rootCamera.pos.x,
                (float) -rootCamera.pos.y, (float) -rootCamera.pos.z).mul(new Matrix4f(portal.toRoot))
                .mul(new Matrix4f(portal.affine.meshToSource()));
        }
        ApertureDescriptor geometry = portal.scene.geometry();
        return new Matrix4f(rootCamera.viewRotationMatrix).translate((float) -rootCamera.pos.x,
            (float) -rootCamera.pos.y, (float) -rootCamera.pos.z).mul(new Matrix4f(portal.toRoot))
            .translate(geometry.originX(), geometry.originY(), geometry.originZ());
    }

    private static PortalTerrainMaterials shadedMaterials() {
        if (!PortalShaderScope.shaders() || !PortalStencilRenderer.instance().deferredActive() || !IrisMeshFrame.available()) {
            return null;
        }
        return IrisMeshMaterials.current();
    }

    private RenderDimensions childDimensions(RenderDimensions parent) {
        return new RenderDimensions(parent.width(), parent.height(), parent.depth() + 1);
    }

    private PortalViewport childViewport(Portal portal, RenderDimensions dimensions) {
        RenderDimensions child = childDimensions(dimensions);
        return portal.viewport.rescale(dimensions.width(), dimensions.height(), child.width(), child.height());
    }

    private void materialContext(Portal portal, PortalTerrainMaterials materials) {
        if (portal.materials.revision() == materials.revision() && portal.materials.enabled() == materials.enabled()) {
            return;
        }
        portal.generation++;
        portal.restoreSequence = 0L;
        for (Section section : portal.sections.values()) {
            if (!retainMesh(portal, section)) {
                closeSection(section);
            }
        }
        portal.materials = materials;
        portal.sections.clear();
        portal.sortedSections.clear();
        portal.drawSections.clear();
        portal.orderDirty = true;
        portal.sectionsVersion++;
        portal.evicted.clear();
        for (LongIterator sections = portal.scene.sectionKeys().iterator(); sections.hasNext();) {
            portal.dirty.add(sections.nextLong());
        }
    }

    /** Whether this frame draws merged rows, which take their solid and cutout sections from the cached lists, culled on the device. */
    private boolean cachedSections() {
        return tableFrame && streamedViewPath == WormholesClientConfig.StreamedViewPath.MERGED;
    }

    /**
     * Rebuilds the portal's cached section lists after its stream changed: every section with solid or cutout geometry,
     * in the order a per-projection frame sorted them when the list was built, and the sections with translucent
     * geometry in section-map order, sorted per frame on their own.
     */
    private void refreshCachedSections(Portal portal) {
        if (portal.stableVersion == portal.sectionsVersion) {
            return;
        }
        List<MergedProjection.StableSection> stable = new ArrayList<>();
        for (Section section : orderedSections(portal)) {
            PortalGpuMesh solid = drawable(section.layers.get(ChunkSectionLayer.SOLID));
            PortalGpuMesh cutout = drawable(section.layers.get(ChunkSectionLayer.CUTOUT));
            if (solid != null || cutout != null) {
                stable.add(new MergedProjection.StableSection(section.key, solid, cutout));
            }
        }
        portal.stableSections = List.copyOf(stable);
        portal.translucentSections.clear();
        for (Section section : portal.sections.values()) {
            if (!section.layers.isEmpty() && section.layers.get(ChunkSectionLayer.TRANSLUCENT) != null) {
                portal.translucentSections.add(section);
            }
        }
        portal.translucentSortPosition = null;
        portal.stableVersion = portal.sectionsVersion;
    }

    private static PortalGpuMesh drawable(PortalGpuMesh mesh) {
        return mesh != null && mesh.indexCount() > 0 ? mesh : null;
    }

    /** The translucent sections farthest first, sorted again only when the camera moved, ties in section-map order. */
    private List<Section> orderedTranslucent(Portal portal) {
        if (!camera.pos.equals(portal.translucentSortPosition)) {
            portal.sortedTranslucent.clear();
            for (Section section : portal.translucentSections) {
                section.sortDistance = distance(section.key);
                portal.sortedTranslucent.add(section);
            }
            portal.sortedTranslucent.sort(FARTHER_SECTION_FIRST);
            portal.translucentSortPosition = camera.pos;
        }
        return portal.sortedTranslucent;
    }

    private void prepareDestination(Portal portal, RenderDimensions dimensions) {
        stats.phase(FramePhase.TARGETS);
        if (portal.uniformWidth != dimensions.width() || portal.uniformHeight != dimensions.height()) {
            releaseTarget(portal);
            portal.uniformWidth = dimensions.width();
            portal.uniformHeight = dimensions.height();
        }
        portal.target = portal.scene.fullWorld() ? targets.travel(portal.key, dimensions.width(), dimensions.height())
            : targets.scratch(dimensions.depth(), dimensions.width(), dimensions.height());
        materialContext(portal, shadedMaterials != null ? shadedMaterials : shadingActive ? PortalTerrainMaterials.PER_PIXEL : PortalTerrainMaterials.VANILLA);
        stats.phase(FramePhase.BUILDS);
        restoreRetainedMeshes(portal);
        stats.endPhase(FramePhase.BUILDS);
        if (!tableFrame && portal.compositeUniform == null) {
            portal.compositeUniform = compositeUniform(new PortalViewport(0, 0,
                portal.scene.geometry().parentPortalKey() == 0 ? frameWidth : dimensions.width(),
                portal.scene.geometry().parentPortalKey() == 0 ? frameHeight : dimensions.height()));
        }
        if (!portal.apertureReady) {
            portal.apertureMesh = apertureMesh(portal);
            portal.apertureReady = true;
        }
        if (portal.environment == null) {
            portal.environment = new PortalEnvironmentRenderer();
        }
        stats.endPhase(FramePhase.TARGETS);
        if (portal.plannedEnvironment) {
            portal.plannedEnvironment = false;
        } else {
            stats.phase(FramePhase.ENVIRONMENT);
            portal.environment.prepare(portal.scene.environment(), portal.scene.contentReach(), camera);
            stats.endPhase(FramePhase.ENVIRONMENT);
        }
        prepareShading(portal, dimensions);
        if (!tableFrame) {
            stats.phase(FramePhase.UNIFORM_PACK);
            writeViewUniform(portal);
            stats.endPhase(FramePhase.UNIFORM_PACK);
        }
        portal.drawSections.clear();
        stats.phase(FramePhase.CULL_ORDER);
        if (cachedSections()) {
            refreshCachedSections(portal);
            for (Section section : orderedTranslucent(portal)) {
                if (portal.cullFrustum.isVisible(section.bounds)) {
                    portal.drawSections.add(section);
                }
            }
        } else {
            for (Section section : orderedSections(portal)) {
                section.transform = null;
                if (portal.cullFrustum.isVisible(section.bounds)) {
                    portal.drawSections.add(section);
                }
            }
        }
        stats.endPhase(FramePhase.CULL_ORDER);
        stats.phase(FramePhase.TRANSLUCENT_SORT);
        for (Section section : portal.drawSections) {
            PortalGpuMesh translucent = section.layers.get(ChunkSectionLayer.TRANSLUCENT);
            if (translucent != null) {
                if (translucentSorting == null) {
                    translucentSorting = new ByteBufferBuilder(4096);
                }
                translucent.sort(translucentSorting, (float) (camera.pos.x - (SectionPos.x(section.key) << 4)),
                    (float) (camera.pos.y - (SectionPos.y(section.key) << 4)), (float) (camera.pos.z - (SectionPos.z(section.key) << 4)));
            }
        }
        stats.endPhase(FramePhase.TRANSLUCENT_SORT);
    }

    private void clearDestinationSky(Portal portal, RenderDimensions dimensions, ProjectionType projectionType) {
        try (RenderPass clear = destinationPass(portal, Optional.of(portal.environment.fogData().color))) {
        }
        RenderSystem.setProjectionMatrix(targets.projection(dimensions.depth()).getBuffer(frameProjection), projectionType);
        if (portal.skyKind != StreamedShading.SKY_NONE) {
            if (portal.environment.skybox()) {
                try (RenderPass pass = destinationPass(portal, Optional.empty())) {
                    drawSky(pass, portal);
                }
            }
            return;
        }
        portal.environment.renderSky(portal.scene.fullWorld() ? targets.travelSky(portal.key) : targets.sky(dimensions.depth()), portal.target);
        // the game's sky may write depth (the End's sky is a cube); the aperture must publish sky depth for what is sky, or a
        // temporal renderer drags the sky with the camera
        RenderSystem.getDevice().createCommandEncoder().clearDepthTexture(portal.target.getDepthTexture(), 0.0D);
    }

    /**
     * The shading renderer's sky over the whole view: the quad's transform slot carries the portal camera's inverse
     * view-projection and its texture slot the source-to-destination rotation, which the renderer's sky stage reads.
     */
    private void drawSky(RenderPass pass, Portal portal) {
        Matrix4f inverseViewProjection = new Matrix4f(frameProjection).mul(camera.viewRotationMatrix).invert();
        Matrix4f rotation = new Matrix4f(portal.shadeTransform).setTranslation(0.0f, 0.0f, 0.0f);
        GpuBufferSlice transform = RenderSystem.getDynamicUniforms().writeTransform(
            new DynamicGpuData.Transform(inverseViewProjection, WHITE, new Vector3f(), rotation));
        pass.setPipeline(pipelines.sky(pass));
        RenderSystem.bindDefaultUniforms(pass);
        pass.setUniform("DynamicTransforms", transform);
        pass.setUniform("Portal", portal.viewUniform);
        shading.bindSky(pass);
        layerMesh.draw(pass);
    }

    /**
     * What the shading renderer may do with this view, and the map from the mesh's camera-relative source position to
     * the block's real destination position relative to the main camera: {@code R * p + (R * contentCamera + t - mainCamera)}
     * for the portal's source-to-destination transform {@code (R, t)}. The terrain's texture matrix slot carries it.
     */
    private void prepareShading(Portal portal, RenderDimensions dimensions) {
        int mode = StreamedShading.SHADE_VANILLA;
        if (shadingActive) {
            EnvironmentState environment = portal.scene.environment();
            Matrix4d sourceToDestination = PortalProjection.destinationToSource(environment.transform()).invert();
            Vector3d shift = sourceToDestination.transformPosition(new Vector3d(camera.pos.x, camera.pos.y, camera.pos.z))
                .sub(rootCamera.pos.x, rootCamera.pos.y, rootCamera.pos.z);
            portal.shadeTransform.set(sourceToDestination).setTranslation((float) shift.x, (float) shift.y, (float) shift.z);
            portal.shadeDeterminant = sourceToDestination.determinant3x3() < 0.0D ? -1.0f : 1.0f;
            boolean sameLevel = frameLevel != null && portal.affine == null && environment.scale() == 1.0f
                && environment.world().dimensionKey().equals(frameLevel.dimension().identifier().toString());
            DimensionType.Skybox cameraSkybox = frameLevel == null ? DimensionType.Skybox.NONE : frameLevel.dimensionType().skybox();
            DimensionType.Skybox destinationSkybox = portal.environment.skyboxKind();
            mode = shading.shadeMode(sameLevel, cameraSkybox, destinationSkybox, dimensions.depth());
            portal.skyKind = shading.skyKind(cameraSkybox, destinationSkybox);
        } else {
            portal.shadeTransform.identity();
            portal.shadeDeterminant = 1.0f;
            portal.skyKind = StreamedShading.SKY_NONE;
        }
        portal.shadeMode = mode;
    }

    /**
     * The view's Portal block for this frame: the clip plane relative to the view's camera, the viewport, the depth
     * transform, the shade mode with the destination rotation's handedness, and the shading renderer's frame re-based on
     * the view's camera in the destination.
     */
    private void writeViewUniform(Portal portal) {
        if (portal.viewUniform == null) {
            portal.viewUniform = RenderSystem.getDevice().createBuffer(() -> "Portal view", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST, VIEW_UNIFORM_BYTES);
        }
        Vector4f plane = portal.scene.fullWorld() ? new Vector4f(0.0f) : cameraPlane(portal);
        PortalViewport viewport = portal.viewport;
        boolean zeroToOne = ClientRenderAccess.zeroToOneDepth();
        ByteBuffer data = MemoryUtil.memAlloc(VIEW_UNIFORM_BYTES);
        try {
            data.putFloat(plane.x).putFloat(plane.y).putFloat(plane.z).putFloat(plane.w);
            data.putFloat(viewport.width()).putFloat(viewport.height()).putFloat(viewport.x()).putFloat(viewport.y());
            data.putFloat(zeroToOne ? 1.0f : 0.5f).putFloat(zeroToOne ? 0.0f : 0.5f).putFloat(0.0f).putFloat(0.0f);
            data.putFloat(portal.shadeMode).putFloat(portal.shadeDeterminant).putFloat(portal.skyKind != StreamedShading.SKY_NONE ? 1.0f : 0.0f)
                .putFloat(portal.skyKind);
            if (shadingActive) {
                Vector3d destinationCamera = new Matrix4d(portal.shadeTransform).transformPosition(new Vector3d())
                    .add(rootCamera.pos.x, rootCamera.pos.y, rootCamera.pos.z);
                shading.writeFrame(data, camera.viewRotationMatrix, frameProjection, destinationCamera.x, destinationCamera.y, destinationCamera.z,
                    portal.target.width, portal.target.height, portal.environment.skyboxKind());
                shading.writeClouds(data, destinationCamera.x, destinationCamera.y, destinationCamera.z);
            } else {
                for (int offset = 0; offset < StreamedShading.FRAME_BYTES + StreamedShading.CLOUD_BYTES; offset += Float.BYTES) {
                    data.putFloat(0.0f);
                }
            }
            data.flip();
            RenderSystem.getDevice().createCommandEncoder().writeToBuffer(portal.viewUniform.slice(), data);
        } finally {
            MemoryUtil.memFree(data);
        }
    }

    private Matrix4f clippedProjection(Portal portal) {
        return clippedProjection(portal, camera);
    }

    private Matrix4f clippedProjection(Portal portal, CameraRenderState view) {
        if (portal.scene.fullWorld()) {
            return new Matrix4f(frameProjection);
        }
        return PortalProjection.clip(frameProjection, view.viewRotationMatrix, cameraPlane(portal, view),
            ClientRenderAccess.zeroToOneDepth());
    }

    private Vector4f cameraPlane(Portal portal) {
        return cameraPlane(portal, camera);
    }

    private static Vector4f cameraPlane(Portal portal, CameraRenderState view) {
        if (portal.scene.fullWorld()) {
            return new Vector4f(0.0f);
        }
        AperturePolygon.Plane plane = portal.contentPlane();
        float side = portal.scene.geometry().frontSide() ? 1 : -1;
        return new Vector4f(side * (float) plane.x(), side * (float) plane.y(), side * (float) plane.z(),
            side * (float) plane.signedDistance(new Vec3d(view.pos.x, view.pos.y, view.pos.z)));
    }

    private void drawDestinationSolid(Portal portal, PortalFeatureRenderer features) {
        try (RenderPass pass = destinationPass(portal, Optional.empty())) {
            drawTerrain(portal, ChunkSectionLayer.SOLID, pass);
            drawTerrain(portal, ChunkSectionLayer.CUTOUT, pass);
            stats.phase(FramePhase.FEATURES);
            features.executeSolid(pass);
            stats.endPhase(FramePhase.FEATURES);
        }
    }

    /**
     * The portals seen through this one, each rendered as its own tree and composited into this view. A child prepares
     * its own environment on the way (its lightmap renders into an 8-bit texture) and chooses its own feature pipelines,
     * so the parent's pipeline cache, whose pipelines target the view's colour format, steps aside while the child renders.
     */
    private void drawNestedDestinations(Portal portal, RenderDimensions dimensions, PipelineCache featurePipelines, PipelineCache previousPipelines) {
        int previousCeiling = recursionCeiling;
        recursionCeiling = branchCeiling(previousCeiling, dimensions.depth(), portal.scene.geometry().recursionDepth());
        try {
            Matrix4d childSpace = new Matrix4d(portal.contentToRoot)
                .mul(PortalProjection.destinationToSource(portal.scene.environment().transform()));
            for (Portal child : portals.values()) {
                if (child.scene.geometry().parentPortalKey() != portal.key) {
                    continue;
                }
                if (featurePipelines != null) {
                    RenderSystem.setCurrentPipelineCache(previousPipelines);
                }
                boolean drawn;
                try {
                    drawn = renderTree(child, childSpace, childViewport(portal, dimensions), portal.coverage, childDimensions(dimensions));
                } finally {
                    if (featurePipelines != null) {
                        RenderSystem.setCurrentPipelineCache(featurePipelines);
                    }
                }
                if (drawn) {
                    stats.phase(FramePhase.PASS_ENCODE);
                    try (RenderPass pass = destinationPass(portal, Optional.empty())) {
                        composite(child, portal, pass);
                    }
                    stats.endPhase(FramePhase.PASS_ENCODE);
                }
                camera = portal.contentCamera;
            }
        } finally {
            recursionCeiling = previousCeiling;
            camera = portal.contentCamera;
        }
    }

    private void drawDestinationTranslucent(Portal portal, PortalFeatureRenderer features) {
        try (RenderPass pass = destinationPass(portal, Optional.empty())) {
            if (shadingActive && shading.shadesWater()) {
                shading.captureScene();
            }
            drawTerrain(portal, ChunkSectionLayer.TRANSLUCENT, pass);
            stats.phase(FramePhase.FEATURES);
            features.executeTranslucent(pass);
            stats.endPhase(FramePhase.FEATURES);
            if (portal.skyKind == StreamedShading.SKY_NONE) {
                portal.environment.renderClouds(pass);
            }
        }
    }

    private RenderPass destinationPass(Portal portal, Optional<Vector4fc> clear) {
        PortalViewport viewport = portal.viewport;
        return PortalPasses.open(() -> "Wormholes destination",
            portal.target.getColorTextureView(), clear, portal.target.getDepthTextureView(),
            clear.isPresent() ? OptionalDouble.of(0.0) : OptionalDouble.empty(),
            new RenderPass.RenderArea(viewport.x(), viewport.y(), viewport.width(), viewport.height()));
    }

    private void drawTerrain(Portal portal, ChunkSectionLayer layer, RenderPass pass) {
        boolean reflected = portal.contentToRoot.determinant3x3() < 0;
        pass.setPipeline(tableFrame ? pipelines.tableTerrain(layer, reflected, rgss, pass) : pipelines.terrain(layer, reflected, rgss, pass));
        RenderSystem.bindDefaultUniforms(pass);
        pass.setUniform("Sampler0", Minecraft.getInstance().getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).textureView(),
            terrainSampler);
        pass.setUniform("Sampler2", portal.environment.lightmap(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
        if (tableFrame) {
            table.bind(pass, portal.tableRow);
        } else {
            pass.setUniform("Portal", portal.viewUniform);
        }
        for (Section section : portal.drawSections) {
            PortalGpuMesh mesh = section.layers.get(layer);
            if (mesh == null) {
                continue;
            }
            if (section.transform == null) {
                section.transform = RenderSystem.getDynamicUniforms().writeTransform(terrainTransform(camera, section.key, portal.shadeTransform));
            }
            pass.setUniform("DynamicTransforms", section.transform);
            mesh.draw(pass);
            terrainDraws++;
            frameTerrainDraws++;
            portal.lastDrawFrame = preparedFrame;
        }
    }

    private static void clearTerrainTransforms(Portal portal) {
        for (Section section : portal.drawSections) {
            section.transform = null;
        }
    }

    private static PortalGpuMesh fullscreenMesh() {
        try (ByteBufferBuilder allocation = new ByteBufferBuilder(128)) {
            BufferBuilder builder = new BufferBuilder(allocation, PrimitiveTopology.QUADS, DefaultVertexFormat.POSITION);
            builder.addVertex(-1, -1, 0);
            builder.addVertex(1, -1, 0);
            builder.addVertex(1, 1, 0);
            builder.addVertex(-1, 1, 0);
            try (MeshData mesh = builder.buildOrThrow()) {
                return new PortalGpuMesh(mesh, null);
            }
        }
    }

    private void releaseFrameTargets() {
        if (translucentSorting != null) {
            translucentSorting.close();
            translucentSorting = null;
        }
        targets.close();
        depthCopy.close();
        if (table != null) {
            table.close();
            table = null;
        }
        if (merged != null) {
            merged.close();
            merged = null;
        }
        portalLayer = null;
        portalViewDepth = null;
        if (layerMesh != null) {
            layerMesh.close();
            layerMesh = null;
        }
    }

    private List<Section> orderedSections(Portal portal) {
        if (portal.orderDirty || !camera.pos.equals(portal.sortPosition)) {
            portal.sortedSections.clear();
            for (Section section : portal.sections.values()) {
                if (!section.layers.isEmpty()) {
                    section.sortDistance = distance(section.key);
                    portal.sortedSections.add(section);
                }
            }
            portal.sortedSections.sort(FARTHER_SECTION_FIRST);
            portal.sortPosition = camera.pos;
            portal.orderDirty = false;
        }
        return portal.sortedSections;
    }

    private static PortalGpuMesh apertureMesh(Portal portal) {
        if (portal.affine != null) {
            ApertureDescriptor local = portal.affine.localGeometry();
            int subdivisions = PortalApertureMesh.subdivisions(requestedShapeSubdivisions(), local.apertureWidth(), local.apertureHeight());
            portal.apertureSubdivisions = subdivisions;
            portal.apertureFeather = edgeFeather();
            portal.apertureShape = portal.affine.localShape().mesh(subdivisions, local.apertureMask());
            return PortalApertureMesh.shaped(portal.apertureShape, portal.affine.localAperture(), local);
        }
        if (!portal.aperture.hasShape()) {
            return PortalApertureMesh.quads(portal.aperture, portal.geometry);
        }
        int requested = requestedShapeSubdivisions();
        int subdivisions = PortalApertureMesh.subdivisions(requested, portal.geometry.apertureWidth(), portal.geometry.apertureHeight());
        if (subdivisions < requested) {
            LOGGER.info("Shaped portal {} spans {}x{} cells and uses {} edge subdivisions instead of {} to stay within the mesh budget",
                portal.key, portal.geometry.apertureWidth(), portal.geometry.apertureHeight(), subdivisions, requested);
        }
        portal.apertureSubdivisions = subdivisions;
        portal.apertureFeather = edgeFeather();
        portal.apertureShape = portal.aperture.planeShape().mesh(subdivisions, PortalApertureMesh.renderMask(portal.geometry, portal.aperture.planeShape()));
        return PortalApertureMesh.shaped(portal.apertureShape, portal.aperture, portal.geometry);
    }

    /** The edge subdivisions the portal's shaped aperture mesh is built with under the current settings. */
    private static int shapeSubdivisions(Portal portal) {
        ApertureDescriptor geometry = portal.affine == null ? portal.geometry : portal.affine.localGeometry();
        return PortalApertureMesh.subdivisions(requestedShapeSubdivisions(), geometry.apertureWidth(), geometry.apertureHeight());
    }

    private static boolean apertureSettingsCurrent(Portal portal) {
        if (!portal.apertureReady) {
            return true;
        }
        if (portal.affine == null && !portal.aperture.hasShape()) {
            return true;
        }
        return portal.apertureSubdivisions == shapeSubdivisions(portal) && portal.apertureFeather == edgeFeather();
    }

    private static void closeAperture(Portal portal) {
        if (portal.apertureMesh != null) {
            portal.apertureMesh.close();
            portal.apertureMesh = null;
        }
        if (portal.featherUniform != null) {
            portal.featherUniform.close();
            portal.featherUniform = null;
        }
        portal.featherColor = null;
        portal.apertureShape = null;
        portal.apertureReady = false;
    }

    private static int requestedShapeSubdivisions() {
        WormholesClient client = WormholesClient.instance();
        return client == null ? WormholesClientConfig.DEFAULT_PORTAL_SHAPE_SUBDIVISIONS : client.config().portalShapeSubdivisions;
    }

    private static float edgeFeather() {
        WormholesClient client = WormholesClient.instance();
        return client == null ? 0.0f : (float) client.config().portalEdgeFeather;
    }

    private Matrix4f affineApertureView(Portal portal) {
        return new Matrix4f(camera.viewRotationMatrix).translate((float) -camera.pos.x, (float) -camera.pos.y, (float) -camera.pos.z)
            .mul(new Matrix4f(portal.affine.meshToSource()));
    }

    private GpuBufferSlice transform(int x, int y, int z) {
        Matrix4f modelView = new Matrix4f(camera.viewRotationMatrix).translate((float) (x - camera.pos.x), (float) (y - camera.pos.y), (float) (z - camera.pos.z));
        return RenderSystem.getDynamicUniforms().writeTransform(modelView);
    }

    /** The section's transform; the portal block pipelines sample through no texture matrix, so that slot carries the shading transform. */
    static DynamicGpuData.Transform terrainTransform(CameraRenderState camera, long sectionKey, Matrix4fc shadeTransform) {
        Vector3f offset = new Vector3f((float) ((SectionPos.x(sectionKey) << 4) - camera.pos.x),
            (float) ((SectionPos.y(sectionKey) << 4) - camera.pos.y), (float) ((SectionPos.z(sectionKey) << 4) - camera.pos.z));
        return new DynamicGpuData.Transform(camera.viewRotationMatrix, WHITE, offset, shadeTransform);
    }

    static DynamicGpuData.Transform shaderTerrainTransform(CameraRenderState camera, long sectionKey) {
        Matrix4f modelView = new Matrix4f(camera.viewRotationMatrix).translate(
            (float) ((SectionPos.x(sectionKey) << 4) - camera.pos.x),
            (float) ((SectionPos.y(sectionKey) << 4) - camera.pos.y),
            (float) ((SectionPos.z(sectionKey) << 4) - camera.pos.z));
        return new DynamicGpuData.Transform(modelView, WHITE, new Vector3f(), IDENTITY_TEXTURE);
    }

    static GpuBuffer compositeUniform(PortalViewport viewport) {
        return uniform(new Vector4f(0.0f), viewport, StreamedShading.SHADE_VANILLA, 1.0f);
    }

    /** The Portal block: clip plane, target size and origin, depth transform, and the shade mode with the destination rotation's handedness. */
    private static GpuBuffer uniform(Vector4f plane, PortalViewport viewport, int shadeMode, float shadeDeterminant) {
        ByteBuffer data = MemoryUtil.memAlloc(64);
        try {
            data.putFloat(plane.x).putFloat(plane.y).putFloat(plane.z).putFloat(plane.w);
            data.putFloat(viewport.width()).putFloat(viewport.height()).putFloat(viewport.x()).putFloat(viewport.y());
            boolean zeroToOne = ClientRenderAccess.zeroToOneDepth();
            data.putFloat(zeroToOne ? 1.0f : 0.5f).putFloat(zeroToOne ? 0.0f : 0.5f).putFloat(0.0f).putFloat(0.0f);
            data.putFloat(shadeMode).putFloat(shadeDeterminant).putFloat(0.0f).putFloat(0.0f).flip();
            return RenderSystem.getDevice().createBuffer(() -> "Portal parameters", GpuBuffer.USAGE_UNIFORM, data);
        } finally {
            MemoryUtil.memFree(data);
        }
    }

    private static GpuSampler sampler() {
        return RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
    }

    private double distance(long key) {
        double x = (SectionPos.x(key) << 4) + 8.0 - camera.pos.x;
        double y = (SectionPos.y(key) << 4) + 8.0 - camera.pos.y;
        double z = (SectionPos.z(key) << 4) + 8.0 - camera.pos.z;
        return x * x + y * y + z * z;
    }

    private static boolean visiblePortal(Portal portal, Vec3d eye, CameraRenderState camera) {
        return camera.cullFrustum == null || Math.abs(portal.sourcePlane().signedDistance(eye)) < 0.2
            || camera.cullFrustum.isVisible(portal.bounds);
    }

    private boolean visibleSection(Portal portal, long key) {
        int x = SectionPos.x(key) << 4;
        int y = SectionPos.y(key) << 4;
        int z = SectionPos.z(key) << 4;
        return portal.cullFrustum.isVisible(new AABB(x - 1, y - 1, z - 1, x + 17, y + 17, z + 17));
    }

    private void release(Portal portal) {
        for (Section section : portal.sections.values()) {
            if (!retainMesh(portal, section)) {
                closeSection(section);
            }
        }
        portal.sections.clear();
        portal.sortedSections.clear();
        portal.drawSections.clear();
        portal.orderDirty = true;
        portal.sectionsVersion++;
        releaseTarget(portal);
        if (portal.environment != null) {
            portal.environment.close();
            portal.environment = null;
        }
        closeAperture(portal);
        closeSurface(portal);
    }

    private void fail(Portal portal, Failure kind, Throwable failure) {
        if (!portal.active) {
            return;
        }
        if (portal.failure != kind) {
            if (kind == Failure.CONTENT) {
                LOGGER.error("Native portal {} has invalid section content; waiting for updated content", portal.key, failure);
            } else {
                LOGGER.error("Native portal {} is unavailable after {} failure; retrying native rendering in five seconds", portal.key, kind, failure);
            }
        }
        portal.failure = kind;
        portal.active = false;
        portal.retryAt = System.nanoTime() + RETRY_NANOS;
        portal.generation++;
        release(portal);
    }

    void retryUnavailable(long now) {
        for (Portal portal : portals.values()) {
            retry(portal, now);
        }
    }

    private static void retry(Portal portal, long now) {
        if (!portal.active && portal.failure != null && portal.failure != Failure.CONTENT && now - portal.retryAt >= 0L) {
            portal.active = true;
            portal.evicted.clear();
        }
    }

    private static void recovered(Portal portal, Failure kind) {
        if (portal.active && portal.failure == kind) {
            portal.failure = null;
        }
    }

    private static void releaseTarget(Portal portal) {
        portal.target = null;
        if (portal.compositeUniform != null) {
            portal.compositeUniform.close();
            portal.compositeUniform = null;
        }
        if (portal.viewUniform != null) {
            portal.viewUniform.close();
            portal.viewUniform = null;
        }
        if (portal.parentClip != null) {
            portal.parentClip.close();
            portal.parentClip = null;
        }
    }

    private boolean retainMesh(Portal portal, Section section) {
        section.transform = null;
        if (section.identity == null || portal.failure != null || portal.dirty.contains(section.key)
            || portal.building.contains(section.key) || section.revision != portal.scene.revision(section.key)) {
            return false;
        }
        RetainedMeshKey key = new RetainedMeshKey(section.identity, section.key, portal.materials);
        Section previous = removeRetainedMesh(key);
        if (previous != null) {
            removeMeshProof(previous.identity);
            closeSection(previous);
        }
        section.identity.references((reference, bytes) -> {
            int references = retainedProofReferences.getOrDefault(reference, 0);
            if (references == 0) {
                retainedProofBytes += bytes;
            }
            retainedProofReferences.put(reference, references + 1);
        });
        section.retainedSequence = ++retainedSequence;
        retainedMeshes.put(key, section);
        retainedMeshOrder.put(section.retainedSequence, key);
        while (!retainedMeshes.isEmpty() && (retainedProofBytes > 32L * 1024 * 1024 || gpuBytes > MAX_GPU_BYTES)) {
            evictRetainedMesh();
        }
        return true;
    }

    private boolean reuseMesh(Portal portal, long sectionKey) {
        Section cached = cachedMesh(portal, sectionKey);
        if (cached == null) {
            return false;
        }
        boolean matches = portal.scene.matchesMeshIdentity(sectionKey, cached.identity);
        removeRetainedMesh(new RetainedMeshKey(cached.identity, sectionKey, portal.materials));
        if (!matches) {
            removeMeshProof(cached.identity);
            closeSection(cached);
            return false;
        }
        installRetainedMesh(portal, cached, portal.scene.revision(sectionKey));
        return true;
    }

    private void restoreRetainedMeshes(Portal portal) {
        if (buildBudgetNanos <= 0L || retainedMeshes.isEmpty() || !portal.active || portal.failure != null) {
            return;
        }
        PortalScene.MeshIdentity context = portal.scene.meshContext();
        if (context == null) {
            return;
        }
        long started = System.nanoTime();
        long slice = retainedMeshBudget(buildBudgetNanos, pendingBuilds);
        if (slice == 0L) {
            return;
        }
        long deadline = started + slice;
        try {
            while (System.nanoTime() < deadline) {
                Map.Entry<Long, RetainedMeshKey> candidate = retainedMeshOrder.higherEntry(portal.restoreSequence);
                if (candidate == null) {
                    portal.restoreSequence = 0L;
                    return;
                }
                Section cached = retainedMeshes.get(candidate.getValue());
                portal.restoreSequence = candidate.getKey();
                if (!restorableMesh(portal, context, candidate.getValue())) {
                    continue;
                }
                if (System.nanoTime() >= deadline) {
                    portal.restoreSequence = cached.retainedSequence - 1L;
                    return;
                }
                if (portal.scene.matchesMeshIdentity(cached.key, cached.identity)) {
                    removeRetainedMesh(candidate.getValue());
                    installRetainedMesh(portal, cached, portal.scene.revision(cached.key));
                }
            }
        } finally {
            spendBuildBudget(started);
        }
    }

    private static boolean restorableMesh(Portal portal, PortalScene.MeshIdentity context, RetainedMeshKey key) {
        return portal.materials.equals(key.materials) && context.sameContext(key.identity)
            && !portal.sections.containsKey(key.section) && !portal.building.contains(key.section)
            && portal.scene.revision(key.section) >= 0L;
    }

    private void spendBuildBudget(long started) {
        buildBudgetNanos = Math.max(0L, buildBudgetNanos - (System.nanoTime() - started));
    }

    private void installRetainedMesh(Portal portal, Section cached, long revision) {
        removeMeshProof(cached.identity);
        cached.revision = revision;
        Section previous = portal.sections.put(cached.key, cached);
        if (previous != null) {
            closeSection(previous);
        }
        portal.dirty.remove(cached.key);
        portal.orderDirty = true;
        portal.sectionsVersion++;
        lastBuildPortal = portal.key;
    }

    private void removeMeshProof(PortalScene.MeshIdentity identity) {
        identity.references((reference, bytes) -> {
            int references = retainedProofReferences.get(reference);
            if (references == 1) {
                retainedProofReferences.remove(reference);
                retainedProofBytes -= bytes;
            } else {
                retainedProofReferences.put(reference, references - 1);
            }
        });
    }

    private void evictRetainedMesh() {
        Map.Entry<RetainedMeshKey, Section> entry = retainedMeshes.entrySet().iterator().next();
        removeRetainedMesh(entry.getKey());
        removeMeshProof(entry.getValue().identity);
        closeSection(entry.getValue());
    }

    private Section removeRetainedMesh(RetainedMeshKey key) {
        Section removed = retainedMeshes.remove(key);
        if (removed != null) {
            retainedMeshOrder.remove(removed.retainedSequence);
        }
        return removed;
    }

    private void clearRetainedMeshes() {
        while (!retainedMeshes.isEmpty()) {
            evictRetainedMesh();
        }
    }

    private record RetainedMeshKey(PortalScene.MeshIdentity identity, long section, PortalTerrainMaterials materials) {
        @Override
        public int hashCode() {
            return 31 * (31 * identity.contextHash() + Long.hashCode(section)) + materials.hashCode();
        }

        @Override
        public boolean equals(Object value) {
            return this == value || value instanceof RetainedMeshKey other && section == other.section
                && materials.equals(other.materials) && identity.sameContext(other.identity);
        }
    }

    private void closeSection(Section section) {
        section.transform = null;
        for (PortalGpuMesh mesh : section.layers.values()) {
            gpuBytes -= mesh.bytes();
            mesh.close();
        }
    }

    private record MeshCompletion(Portal portal, long key, long revision, int generation, PortalScene.MeshIdentity identity, PortalSectionMesh mesh, Throwable failure) {
    }

    private record RenderDimensions(int width, int height, int depth) {
    }

    private enum Failure {
        CONTENT,
        FRAME,
        SECTION,
        FEATURES
    }

    private static final class Portal {
        private final int key;
        private PortalScene scene;
        private ApertureDescriptor geometry;
        private final Matrix4d toRoot = new Matrix4d();
        private final Matrix4d contentToRoot = new Matrix4d();
        private final List<Section> drawSections = new ArrayList<>();
        private final List<Section> sortedSections = new ArrayList<>();
        private Vec3 sortPosition;
        private boolean orderDirty = true;
        /** Advances whenever a section is added, removed, rebuilt or dropped, or the stream is released. */
        private long sectionsVersion;
        private long stableVersion = -1L;
        private List<MergedProjection.StableSection> stableSections = List.of();
        private final List<Section> translucentSections = new ArrayList<>();
        private final List<Section> sortedTranslucent = new ArrayList<>();
        private Vec3 translucentSortPosition;
        private CameraRenderState camera;
        private CameraRenderState contentCamera;
        private Frustum cullFrustum;
        private boolean rendered;
        private long lastDrawFrame = -1L;
        private long lastCompositeFrame = -1L;
        private boolean rendering;
        private GpuBuffer parentClip;
        private int parentClipWidth;
        private int parentClipHeight;
        private ApertureDescriptor parentClipGeometry;
        private ViewStreamMessage.PortalAffine parentClipAffine;
        private final Matrix4d parentClipToRoot = new Matrix4d();
        private PortalViewport viewport;
        private ApertureCoverage coverage;
        private int uniformWidth;
        private int uniformHeight;
        private AperturePolygon aperture;
        private AffinePortalSurface affine;
        private AABB bounds;
        private final Long2ObjectOpenHashMap<Section> sections = new Long2ObjectOpenHashMap<>();
        private final LongLinkedOpenHashSet dirty = new LongLinkedOpenHashSet();
        private long nextSection;
        private long residentSection;
        private long initialSection;
        private boolean hasResidentBuild;
        private boolean hasInitialBuild;
        private final LongArrayList residentQueue = new LongArrayList(BUILD_SLOTS);
        private final LongArrayList initialQueue = new LongArrayList(BUILD_SLOTS);
        private boolean residentTruncated;
        private boolean initialTruncated;
        private final LongOpenHashSet building = new LongOpenHashSet();
        private final LongOpenHashSet evicted = new LongOpenHashSet();
        private long cameraSection = Long.MIN_VALUE;
        private long restoreSequence;
        private boolean active = true;
        private Failure failure;
        private long contentFailureSection;
        private long retryAt;
        private int generation;
        private PortalTerrainMaterials materials = PortalTerrainMaterials.VANILLA;
        private int shadeMode = StreamedShading.SHADE_VANILLA;
        private int skyKind = StreamedShading.SKY_NONE;
        private float shadeDeterminant = 1.0f;
        private final Matrix4f shadeTransform = new Matrix4f();
        private TextureTarget target;
        private PortalEnvironmentRenderer environment;
        private PortalGpuMesh apertureMesh;
        private boolean apertureReady;
        private ShapeMesh apertureShape;
        private int apertureSubdivisions;
        private float apertureFeather;
        private GpuBuffer featherUniform;
        private EnvironmentState.Color featherColor;
        private float featherWidth;
        private GpuBuffer compositeUniform;
        private GpuBuffer viewUniform;
        private int planIndex = -1;
        private int tableRow = -1;
        private Portal planParent;
        private StreamDemand plannedDemand;
        private final Matrix4d plannedToRoot = new Matrix4d();
        private boolean plannedEnvironment;
        private StyleSurface surface;
        /** Drawn from its style surface this frame. */
        private boolean styled;
        /** A root whose tree holds a portal drawn from its style surface this frame. */
        private boolean styledTree;
        private long surfaceFrame = -1L;

        private Portal(int key, PortalScene scene) {
            this.key = key;
            this.scene = scene;
            updateGeometry();
        }

        private AperturePolygon renderAperture() {
            return affine == null ? aperture : affine.localAperture();
        }

        private AperturePolygon.Plane sourcePlane() {
            return affine == null ? aperture.plane() : affine.plane();
        }

        private AperturePolygon.Plane contentPlane() {
            return affine == null ? aperture.plane() : AffinePortalSurface.transformedPlane(affine.plane(),
                affineContentSpace(new Matrix4d(), affine.sample(), scene.environment()));
        }

        private void updateAffine() {
            ViewStreamMessage.PortalAffine sample = scene.affine();
            if (sample == null && affine == null || affine != null && sample == affine.sample()) {
                return;
            }
            if (parentClip != null) {
                parentClip.close();
                parentClip = null;
            }
            AffinePortalSurface previous = affine;
            affine = sample == null ? null : new AffinePortalSurface(sample, previous);
            if (affine == null || !affine.sameShape(previous)) {
                closeAperture(this);
            }
            if (affine == null) {
                updateGeometry();
            } else {
                bounds = affine.bounds();
            }
        }

        private void updateGeometry() {
            geometry = scene.geometry();
            aperture = AperturePolygon.from(geometry);
            Vec3d min = aperture.point(0, 0);
            Vec3d max = aperture.point(scene.geometry().apertureWidth(), scene.geometry().apertureHeight());
            bounds = new AABB(min.x(), min.y(), min.z(), max.x(), max.y(), max.z()).inflate(0.01);
        }
    }

    private static final class Section {
        private final long key;
        private long revision;
        private PortalScene.MeshIdentity identity;
        private long retainedSequence;
        private double sortDistance;
        private final AABB bounds;
        private final EnumMap<ChunkSectionLayer, PortalGpuMesh> layers = new EnumMap<>(ChunkSectionLayer.class);
        private GpuBufferSlice transform;

        private Section(long key, long revision) {
            this.key = key;
            this.revision = revision;
            int x = SectionPos.x(key) << 4;
            int y = SectionPos.y(key) << 4;
            int z = SectionPos.z(key) << 4;
            bounds = new AABB(x - 1, y - 1, z - 1, x + 17, y + 17, z + 17);
        }
    }
}
