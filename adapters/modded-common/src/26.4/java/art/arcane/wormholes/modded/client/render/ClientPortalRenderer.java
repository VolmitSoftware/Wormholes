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
import art.arcane.wormholes.modded.client.render.iris.IrisDestinationWorld;
import art.arcane.wormholes.modded.client.render.metal.MetalPortalTaa;
import art.arcane.wormholes.modded.client.render.iris.IrisDimensionPipelines;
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
import art.arcane.wormholes.modded.client.PortalOpening;
import art.arcane.optics.aperture.ApertureCoating;
import art.arcane.optics.stream.EnvironmentState;
import art.arcane.optics.stream.ViewStreamMessage;
import art.arcane.optics.frame.Frame;
import art.arcane.optics.frame.Similarity;
import art.arcane.optics.frame.OpticTransform;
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
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.renderpearl.api.textures.AddressMode;
import com.mojang.renderpearl.api.textures.FilterMode;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.doubles.DoubleArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.client.Camera;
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
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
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
import org.joml.Quaternionf;
import org.joml.Vector4f;
import org.joml.Vector4fc;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;

import java.lang.invoke.MethodHandles;
import com.mojang.renderpearl.api.device.GpuOutOfMemoryException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Objects;
import java.util.LinkedHashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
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
    static final long RETRY_NANOS = 5_000_000_000L;
    private static final long SECTION_FAILURE_LOG_NANOS = 1_000_000_000L;
    private static final long BUILD_DISPATCH_NANOS = 2_000_000L;
    /** An eye this close to a styled aperture sees it live, so walking through it never meets a held picture. */
    public static final double STYLE_LIVE_DISTANCE = 2.0D;
    private static final Vector4fc WHITE = new Vector4f(1.0f);
    private static final int VIEW_UNIFORM_BYTES = 64 + StreamedShading.FRAME_BYTES + StreamedShading.CLOUD_BYTES + StreamedShading.LOOK_BYTES;
    private static final Matrix4fc IDENTITY_TEXTURE = new Matrix4f();
    private static final Comparator<Section> FARTHER_SECTION_FIRST = Comparator.comparingDouble((Section section) -> section.sortDistance).reversed();
    static final int MESH_WORKERS = Math.max(1, Math.min(Runtime.getRuntime().availableProcessors() - 2, 6));
    /** Completions are drained once a frame, so each worker keeps a second job queued behind the one it is meshing. */
    static final int BUILD_SLOTS = MESH_WORKERS * 2;
    private static final ClientPortalRenderer INSTANCE = new ClientPortalRenderer();
    private final Int2ObjectOpenHashMap<Portal> portals = new Int2ObjectOpenHashMap<>();
    private final PortalChildren<Portal> children = new PortalChildren<>(portals.values(), p -> p.geometry.parentPortalKey());
    /** One second of frames at a high frame rate; an alias idle that long is released and rebuilt when drawn again. */
    private static final long ALIAS_IDLE_FRAMES = 240L;
    private final HashMap<AliasKey, Portal> aliases = new HashMap<>();
    private final FrameRetirement<PortalGpuMesh> retiredMeshes = new FrameRetirement<>();
    private long sectionDrawFailures;
    private long sectionBuildFailures;
    private long lastSectionFailureLog;
    private final ExecutorService compiler = Executors.newFixedThreadPool(MESH_WORKERS, Thread.ofPlatform().daemon()
        .priority(Thread.NORM_PRIORITY - 1).name("Wormholes portal mesher ", 1).factory());
    private final LongArrayList selectionMoved = new LongArrayList();
    private final ConcurrentLinkedQueue<MeshCompletion> meshCompletions = new ConcurrentLinkedQueue<>();
    private final ConcurrentLinkedQueue<CapCompletion> capCompletions = new ConcurrentLinkedQueue<>();
    private final List<Portal> visible = new ArrayList<>();
    private final List<Portal> buildDemand = new ArrayList<>();
    private final List<Portal> shaded = new ArrayList<>();
    private BlockStateModelSet models;
    private PortalPipelines pipelines;
    private final PackRenderRegions packRegions = new PackRenderRegions();
    private PackScenePlacement packScene;
    /** The frame whose views went into the pack's scene before its translucents, so its final pass composites none of them. */
    private long packSceneFrame = -1L;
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
    private boolean directRoots;
    private RenderPass.RenderArea worldViewport;
    private boolean inlineDepth;
    private static final Vector4fc INLINE_DEPTH = new Vector4f(1, 1, 1, 0);
    private boolean preserveDirect;
    private boolean animatedTree;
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
    /** The device's memory report read at the start of this frame; null where the device reports none. */
    private GpuMemoryBudget memory;
    /** The view mesh bytes held when the device last refused an allocation; 0 while no refusal holds. */
    private long refusedAtBytes;
    /** Whether the device refused an allocation since the last trim. */
    private boolean refusedThisFrame;
    /** The mesh bytes the last trim under the refusal left; 0 while none ran since it. */
    private long trimmedBytes;
    /** How far, in sections, a view can show: the client's render distance, which bounds every view's fog. */
    private int reachSections = Integer.MAX_VALUE / 32;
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
    private final ByteBuffer viewUniformData = ByteBuffer.allocateDirect(VIEW_UNIFORM_BYTES).order(ByteOrder.nativeOrder());
    private final ByteBuffer sectionOffset = ByteBuffer.allocateDirect(PortalPipelines.SECTION_OFFSET_BYTES).order(ByteOrder.nativeOrder());
    private boolean rgss;
    private int anisotropy;
    private boolean ambientOcclusion;
    private boolean cutoutLeaves;
    private PortalTerrainMaterials shadedMaterials;
    private boolean drawingShaded;
    /** Pack-shaded views outside the stencil renderer: each view a frame of its destination dimension's pack pipeline. */
    private static boolean packViews;
    /** View frames run through a destination's pipeline, and views that could not run one, since the client started. */
    private long packViewFrames;
    private long materialResets;
    private long packViewSkips;
    private long evictedSections;
    private int recursionCeiling = PortalRenderTargets.DEPTHS;
    private final StreamedProjectionPlan plan = new StreamedProjectionPlan();
    private final List<Portal> planned = new ArrayList<>();
    private final List<ProjectionRow> tableRows = new ArrayList<>();
    private ProjectionTableBuffer table;
    private boolean tableFrame;
    private MergedStreamedRenderer merged;
    private MergedPipelines mergedPipelines;
    private final List<MergedProjection> mergedRows = new ArrayList<>();
    private WormholesClientConfig.StreamedViewPath streamedViewPath = WormholesClientConfig.StreamedViewPath.PER_PROJECTION;
    /** Whether any portal has a style; while none does, frames never look at styles. */
    private boolean anyStyled;
    private int styleRevision = -1;
    private long styleNanos;

    /** Loads the eviction math with the renderer; the first frame over the mesh budget would otherwise load it. */
    private ClientPortalRenderer() {
        try {
            MethodHandles.lookup().ensureInitialized(MeshBudget.class);
        } catch (IllegalAccessException failure) {
            throw new IllegalStateException(failure);
        }
    }

    /** Switches the views drawn outside the stencil renderer under a shader pack between plain and pack-shaded frames. */
    public static void packViews(boolean on) {
        packViews = on;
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
            + " gpuKiB=" + (gpuBytes >> 10) + " targetKiB=" + (targets.bytes() >> 10) + " unavailable=" + failures
            + " packViews=" + packViewFrames + "/" + packViewSkips + " packMaterials=" + (shadedMaterials != null ? "on" : "off")
            + " materialResets=" + materialResets + " evicted=" + evictedSections + " packPlace=" + (packScene == null ? "none" : packScene.mode());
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
        children.invalidate();
        followStyles();
    }

    public void refreshScene(int portalKey, PortalScene scene, boolean resetHistory) {
        Portal portal = portals.get(portalKey);
        if (portal == null) {
            replaceScene(portalKey, scene);
            return;
        }
        boolean changed = !portal.geometry.sameSurface(scene.geometry());
        if (resetHistory || changed) {
            DirectPortalCapture owner = directOwner(portal);
            if (owner != null) {
                owner.forget();
            }
        }
        if (portal.geometry.parentPortalKey() != scene.geometry().parentPortalKey()) children.invalidate();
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
            children.invalidate();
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
            if (portal.scene.style().isNone() || portal.scene.affine() != null || portal.fullWorld() || shadedMaterials != null) {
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
        trimAliases(true);
        for (Portal portal : portals.values()) {
            portal.active = false;
            release(portal);
        }
        portals.clear();
        children.invalidate();
        anyStyled = false;
        clearRetainedMeshes();
        finishBuilds();
        retiredMeshes.closeAll();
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
        markDirty(portal, sectionKey, changed);
    }

    /** Marks a section for building, a changed one ahead of the other rebuilds. */
    private void markDirty(Portal portal, long key, boolean changed) {
        if (changed) {
            portal.dirty.addAndMoveToFirst(key);
        } else {
            portal.dirty.add(key);
        }
        if (portal.sections.containsKey(key)) {
            portal.firstBuilds.remove(key);
            if (changed) {
                portal.rebuilds.addAndMoveToFirst(key);
            } else {
                portal.rebuilds.add(key);
            }
        } else {
            portal.rebuilds.remove(key);
            portal.firstBuilds.add(key);
        }
        if (portal.scene.revision(key) >= 0L && (portal.scene.empty(key) || reusableMesh(portal, key))) {
            portal.cheap.add(key);
        }
    }

    private static void clearDirty(Portal portal, long key) {
        portal.dirty.remove(key);
        portal.rebuilds.remove(key);
        portal.firstBuilds.remove(key);
        portal.cheap.remove(key);
    }

    /** Records whether a resident section holds mesh bytes, which the budget may evict. */
    private static void held(Portal portal, Section section) {
        if (section.layers.isEmpty()) {
            portal.held.remove(section.key);
        } else {
            portal.held.add(section.key);
        }
    }

    public void resourcesReady() {
        RenderSystem.assertOnRenderThread();
        GpuFormat colorFormat = null;
        try {
            resourceReload();
            shading = PortalBackends.streamedShading();
            shading.prepare();
            colorFormat = shading.colorFormat();
            pipelines = preparedPipelines(colorFormat);
        } catch (RuntimeException | LinkageError failure) {
            LOGGER.error("Could not prepare vanilla portal pipelines after resource loading", failure);
        }
        if (pipelines != null) {
            prepareMergedPipelines(colorFormat);
        }
    }

    /** The pipelines follow the colour format of the targets they draw into, which the shading renderer may change between frames. */
    private void followColorFormat(GpuFormat colorFormat) {
        if (pipelines == null || pipelines.colorFormat() == colorFormat) {
            return;
        }
        PortalPipelines replacement = preparedPipelines(colorFormat);
        PortalPipelines previous = pipelines;
        pipelines = replacement;
        previous.close();
        prepareMergedPipelines(colorFormat);
    }

    /**
     * A bank with the table path compiled too, never on the first frame that draws it. Only a fully prepared bank is
     * returned; one that fails is closed here, so no field ever holds a closed bank.
     */
    private static PortalPipelines preparedPipelines(GpuFormat colorFormat) {
        PortalPipelines prepared = new PortalPipelines(colorFormat);
        try {
            prepared.prepare();
            prepared.prepareTable();
        } catch (RuntimeException | LinkageError failure) {
            try {
                prepared.close();
            } catch (RuntimeException cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            throw failure;
        }
        return prepared;
    }

    /** The merged path is optional: without its pipelines streamed views draw through another path, as when they do not compile. */
    private void prepareMergedPipelines(GpuFormat colorFormat) {
        if (mergedPipelines != null) {
            mergedPipelines.close();
            mergedPipelines = null;
        }
        MergedPipelines merged;
        try {
            merged = new MergedPipelines(colorFormat, MergedStreamedRenderer.instanced());
        } catch (RuntimeException | LinkageError failure) {
            LOGGER.error("Could not build the merged streamed view pipelines; streamed views use another path", failure);
            return;
        }
        merged.prepare();
        mergedPipelines = merged;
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
        trim();
        CapCompletion cap;
        while ((cap = capCompletions.poll()) != null) {
            finishCap(cap);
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
            portal.direct = null;
            portal.rendered = false;
            portal.rendering = false;
            portal.target = null;
        }
        for (Portal alias : aliases.values()) {
            alias.rendered = false;
            alias.rendering = false;
            alias.target = null;
        }
    }

    private static void resetProjection(Portal portal) {
        portal.advanceOpening();
        portal.blockedEye = null;
        portal.rendered = false;
        portal.rendering = false;
        portal.target = null;
        portal.planIndex = -1;
        portal.tableRow = -1;
        portal.planParent = null;
        portal.plannedDemand = null;
        portal.directTransform = null;
        portal.plannedEnvironment = false;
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
                retiredMeshes.closeAll();
            }
            return;
        }
        stats.phase(FramePhase.OTHER);
        preparedFrame++;
        if (!PortalStencilRenderer.instance().nested()) {
            closeRetiredMeshes();
        }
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
        trimAliases(true);
        for (Portal portal : portals.values()) {
            portal.generation++;
            portal.materials = PortalTerrainMaterials.VANILLA;
            portal.evicted.clear();
            portal.residency++;
            release(portal);
            for (LongIterator iterator = portal.scene.sectionKeys().iterator(); iterator.hasNext();) {
                markDirty(portal, iterator.nextLong(), false);
            }
        }
        clearRetainedMeshes();
        models = null;
    }

    private void closePipelines() {
        PortalPipelines previous = pipelines;
        pipelines = null;
        packRegions.close();
        if (packScene != null) {
            packScene.close();
        }
        if (previous != null) {
            previous.close();
        }
        if (mergedPipelines != null) {
            mergedPipelines.close();
            mergedPipelines = null;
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
        boolean currentCutoutLeaves = minecraft.options.cutoutLeaves().get();
        if (models != currentModels || currentAmbientOcclusion != ambientOcclusion || currentCutoutLeaves != cutoutLeaves) {
            invalidateMeshes();
            models = currentModels;
            ambientOcclusion = currentAmbientOcclusion;
            cutoutLeaves = currentCutoutLeaves;
        }
        reachSections = minecraft.options.getEffectiveRenderDistance();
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
        worldViewport = shadingActive ? shading.worldViewport(frameWidth, frameHeight) : null;
        RenderDimensions dimensions = new RenderDimensions(main.width, main.height, 0);
        portalLayer = null;
        portalViewDepth = null;
        if (layerMesh == null) {
            layerMesh = fullscreenMesh();
        }
        for (Portal portal : portals.values()) {
            resetProjection(portal);
        }
        for (Portal alias : aliases.values()) {
            resetProjection(alias);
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
        boolean previousDirect = directRoots;
        directRoots = canDrawDirectly(minecraft, dimensions);
        inlineDepth = directRoots && MetalPortalTaa.available();
        preserveDirect = directRoots && planDirectReuse();
        if (previousDirect && !directRoots) {
            forgetDirect();
        }
        if (directRoots) {
            // Direct planning already selected all visible roots in draw order.
            for (Portal portal : planned) {
                animatedTree = false;
                renderRoot(portal, main, dimensions);
            }
        } else if (streamedViewPath != WormholesClientConfig.StreamedViewPath.MERGED) {
            for (Portal portal : portals.values()) {
                if (streamedRoot(portal, minecraft)) {
                    renderRoot(portal, main, dimensions);
                }
            }
        } else {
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
        if (shadedMaterials != null && packFrames()) {
            // every portal in range keeps its destination's pipeline, so a view turning back on screen finds it ready
            Set<String> destinations = new HashSet<>();
            for (Portal portal : portals.values()) {
                if (!portal.active || !sourceCurrent(portal.scene, frameLevel) || portal.scene.environment() == null) {
                    continue;
                }
                IrisMeshCamera selected = meshCamera(portal);
                if (destinations.add(selected.destination())) {
                    IrisDimensionPipelines.prepare(selected);
                }
            }
            IrisDimensionPipelines.retain(destinations);
        } else if (shadedMaterials != null) {
            for (IrisMeshCamera selected : selectedShadedCameras(PortalStencilRenderer.instance().streamedPreparationBudget())) {
                IrisViewPipelines.prepareMesh(selected);
            }
        }
        stats.phase(FramePhase.RESIDENCY);
        if (!directRoots || visible.size() < portals.size()) {
            warmUndrawnViews(minecraft, dimensions);
        }
        stats.endPhase(FramePhase.RESIDENCY);
        stats.phase(FramePhase.BUILDS);
        dispatchBuilds();
        stats.endPhase(FramePhase.BUILDS);
        for (Portal portal : portals.values()) {
            if (!portal.rendered) {
                // Keep the nested uniforms and shadow map while their root is reused. The
                // next refresh should not have to recreate every child's GPU resources.
                DirectPortalCapture owner = preserveDirect ? directOwner(portal) : null;
                if (owner == null || !owner.reuse()) {
                    releaseTarget(portal);
                }
            }
        }
        trimAliases(false);
        targets.endFrame();
        if (merged != null) {
            merged.endFrame();
        }
        this.camera = rootCamera;
    }

    /**
     * Non-overlapping Metal views can share the same colour/depth pair until the world pass.
     * Each scissor owns its pixels. The vanilla sky clears the entire depth texture, so only
     * use this path when the Metal sky draws inside that same scissor.
     */
    private boolean canDrawDirectly(Minecraft minecraft, RenderDimensions dimensions) {
        if (!shadingActive || tableFrame || anyStyled || PortalShaderScope.shaders() || frameLevel == null
            || frameLevel.dimensionType().skybox() != DimensionType.Skybox.OVERWORLD
            || shading.skyKind(DimensionType.Skybox.OVERWORLD, DimensionType.Skybox.OVERWORLD) == StreamedShading.SKY_NONE) {
            return false;
        }
        planned.clear();
        for (Portal portal : portals.values()) {
            if (!streamedRoot(portal, minecraft) || !portal.active || portal.scene.environment() == null) {
                continue;
            }
            StreamDemand demand = selectPortal(portal, rootCamera, new Matrix4d(), frameProjection, null, dimensions,
                CLIP_DEPTH, stats.counting(), null);
            if (demand == null) {
                continue;
            }
            if (portal.shaped()
                || PortalEnvironment.skybox(portal.scene.environment().sky()) != DimensionType.Skybox.OVERWORLD) {
                return false;
            }
            for (Portal other : planned) {
                if (other.plannedDemand.viewport().intersect(demand.viewport()) != null) {
                    return false;
                }
            }
            portal.plannedDemand = demand;
            planned.add(portal);
        }
        return !planned.isEmpty();
    }

    private void forgetDirect() {
        for (Portal portal : portals.values()) {
            portal.direct = null;
        }
    }

    private DirectPortalCapture directOwner(Portal portal) {
        for (int depth = 0; portal != null && depth < PortalRenderTargets.DEPTHS; depth++) {
            int parent = portal.geometry.parentPortalKey();
            if (parent == 0) {
                return portal.direct;
            }
            portal = portals.get(parent);
        }
        return null;
    }

    private boolean planDirectReuse() {
        List<DirectPortalCapture> views = new ArrayList<>(planned.size());
        for (Portal portal : portals.values()) {
            if (portal.plannedDemand == null) {
                portal.direct = null;
                continue;
            }
            if (portal.direct == null) {
                portal.direct = new DirectPortalCapture(new PortalReprojection<>());
            } else if (portal.apertureMesh == null || portal.compositeUniform == null) {
                portal.direct.forget();
            }
            portal.direct.begin(portal.plannedDemand.viewport(), portal.renderAperture().coverageRectangles().size() == 1);
            views.add(portal.direct);
        }
        // Every stream has one owner. Aliases use the same stream, even in a recursive view.
        for (Portal portal : portals.values()) {
            if (!portal.active || !sourceCurrent(portal.scene, frameLevel) || portal.scene.environment() == null) {
                continue;
            }
            DirectPortalCapture owner = directOwner(portal);
            if (owner != null) {
                owner.include(portal.key, portal.scene, portal.opening, portal.sectionsVersion, requestedRecursion(portal), reachSections);
            }
        }
        return DirectPortalCapture.plan(views, rootCamera, frameProjection, frameLevel.getGameTime(), frameWidth, frameHeight);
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
            if (!renderTree(portal, new Matrix4d(), null, null, dimensions) || shadedMaterials != null || portal.apertureMesh == null) {
                return;
            }
            stats.gpuMark(GpuSpan.DESTINATION);
            stats.phase(FramePhase.PASS_ENCODE);
            if (directRoots) {
                visible.add(portal);
                captureViewDepth(portal, main);
                stats.endPhase(FramePhase.PASS_ENCODE);
                return;
            }
            boolean first = portalLayer == null;
            if (first) {
                portalLayer = targets.layer(main.width, main.height);
            }
            visible.add(portal);
            // Upload before opening the pass. Metal consumes this matrix while writing the HDR layer.
            GpuBufferSlice motion = portal.foreignShaded && !surfaceDrawn(portal) && MetalPortalTaa.available()
                ? viewDepthTransform(portal) : null;
            try (RenderPass pass = PortalPasses.open(() -> "Wormholes aperture layer",
                portalLayer.getColorTextureView(), first ? Optional.of(new Vector4f()) : Optional.empty(),
                portalLayer.getDepthTextureView(), first ? OptionalDouble.of(0.0) : OptionalDouble.empty())) {
                composite(portal, null, pass, motion);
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
            int ceiling = branchCeiling(PortalRenderTargets.DEPTHS, 0, requestedRecursion(portal));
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
        for (Portal portal : children.of(parent)) {
            if (!portal.active || !sourceCurrent(portal.scene, frameLevel)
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
                demand.viewport(), childDimensions(dimensions), branchCeiling(ceiling, dimensions.depth(), requestedRecursion(portal)),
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
        for (Portal portal : children.of(parentKey)) {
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
        for (Portal portal : children.of(parentKey)) {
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
                    composite(portal, null, pass, null);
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
        for (Portal child : children.of(portal.key)) {
            resetBranch(child, depth + 1);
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
        stencil.shadedView(portal.apertureMesh, portal.shaped(), apertureView(portal),
            portal.scene.coating(), portal.scene.geometry().mirror(), shaderCamera,
            () -> drawShadedBranch(portal, shaderCamera, dimensions));
    }

    private void drawShadedBranch(Portal portal, PortalShaderCamera shaderCamera, RenderDimensions dimensions) {
        PortalStencilRenderer stencil = PortalStencilRenderer.instance();
        try (PortalStencilRenderer.StreamedScope state = stencil.streamedScope()) {
            drawShaded(portal, shaderCamera, dimensions);
        }
        int previousCeiling = recursionCeiling;
        recursionCeiling = branchCeiling(previousCeiling, dimensions.depth(), requestedRecursion(portal));
        try {
            if (dimensions.depth() + 1 >= recursionCeiling || children.of(portal.key).isEmpty()) {
                return;
            }
            Matrix4d childSpace = new Matrix4d(portal.contentToRoot)
                .mul(PortalProjection.destinationToSource(portal.scene.environment().transform()));
            boolean captured = false;
            for (Portal child : children.of(portal.key)) {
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

    /** The layers a node opens, as its view opens them on the stencil path: a root by {@link PortalViews#depth}, a streamed child by its own depth. */
    private static int requestedRecursion(Portal node) {
        ApertureDescriptor geometry = node.stream().scene.geometry();
        if (geometry.parentPortalKey() != 0) {
            return geometry.recursionDepth();
        }
        WormholesClient client = WormholesClient.instance();
        return PortalViews.depth(geometry, client != null && client.config().clientRecursion);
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
        if (PortalStencilRenderer.instance().nested() || !PortalShaderScope.shaders() || packRegions.probing()) {
            return;
        }
        if (pipelines != null) {
            packRegions.measure(pipelines, frameProjection);
        }
        if (!frameCurrent() || layerMesh == null) {
            return;
        }
        RenderTarget main = ClientRenderAccess.mainTarget(Minecraft.getInstance());
        if (packFrames() && shadedMaterials != null && !shaded.isEmpty()) {
            renderPackViews(main);
        }
        if (visible.isEmpty() || portalLayer == null || packSceneFrame == preparedFrame) {
            return;
        }
        PackRenderRegion region = packRegions.region();
        // the views meet the pack's depth at full resolution, so a pack that drew its scene scaled is read back to full size
        RenderTarget depth = region.identity() ? main : packRegions.resampledMain(pipelines, region);
        try (PortalFramebufferScope framebuffer = PortalFramebufferScope.capture();
             RenderPass pass = PortalPasses.open(() -> "Wormholes shader apertures",
                 main.getColorTextureView(), Optional.empty(), depth.getDepthTextureView(), OptionalDouble.empty())) {
            compositeLayer(pass);
        }
    }

    /**
     * Called as the camera's pack has run its deferred passes, before its translucent geometry: writes this frame's plain
     * views into the pack's opaque scene when the pack has a scene entry. Pack-shaded views keep their own composite. Only
     * the Iris mixin calls this, so nothing Iris is loaded without Iris installed.
     */
    public void placeInPackScene() {
        if (PortalStencilRenderer.instance().nested() || PortalShaderScope.isRendering() || packRegions.probing() || !frameCurrent()) {
            return;
        }
        if (visible.isEmpty() && packScene != null) {
            packScene.close();
            packScene = null;
        }
        if (visible.isEmpty() || portalLayer == null || portalViewDepth == null || rootCamera == null
            || packFrames() && shadedMaterials != null && !shaded.isEmpty()) {
            return;
        }
        if (packScene == null) {
            packScene = new PackScenePlacement();
        }
        try {
            if (packScene.place(portalLayer.getColorTextureView(), portalLayer.getDepthTextureView(), portalViewDepth.getDepthTextureView(),
                packRegions.region(), new Matrix4f(frameProjection).mul(rootCamera.viewRotationMatrix), rootCamera.pos, preparedFrame)) {
                packSceneFrame = preparedFrame;
            }
        } catch (RuntimeException failure) {
            failFrame(failure);
        }
    }

    /** Where the active shader pack draws its scene in its targets; the identity until measured, or with no pack. */
    public PackRenderRegion packRegion() {
        return pipelines == null ? PackRenderRegion.IDENTITY : packRegions.region();
    }

    /** Writes {@code source}, depth a shader pack drew in {@code region}, resampled to full resolution into {@code destination}. */
    public void resamplePackDepth(PackRenderRegion region, GpuTextureView source, RenderTarget destination) {
        packRegions.resample(pipelines, region, source, destination);
    }

    private void compositeLayer(RenderPass pass) {
        try {
            if (layerMesh == null) {
                return;
            }
            try (PortalShaderScope scope = PortalShaderScope.rendering()) {
                if (!visible.isEmpty() && (directRoots || portalLayer != null)) {
                    if (directRoots) {
                        compositeDirect(pass);
                    } else {
                        drawLayer(pass, portalLayer);
                    }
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

    private GpuBufferSlice viewDepthTransform(Portal portal) {
        Matrix4f unclipped = new Matrix4f(frameProjection).mul(clippedProjection(portal).invert());
        return targets.viewDepthTransform().getBuffer(unclipped);
    }

    private void captureViewDepth(Portal portal, RenderTarget main) {
        if (directRoots) {
            // Preserve both matrices until the final depth pass without overwriting a shared uniform.
            Matrix4f aperture = apertureView(portal);
            // Capture rays rotate with the entrance. Their depth comes from the destination lens.
            Matrix4f rotation = portal.camera.viewRotationMatrix;
            // The same transform maps captured scene depth to today's clip space and, in reverse,
            // maps the rotating aperture back to its captured color and depth coordinates.
            if (!portal.direct.reuse()) {
                Matrix4f inverse = clippedProjection(portal).mul(rotation).invert();
                portal.direct.remember(portal.target, inverse, rootCamera, frameProjection, frameLevel.getGameTime(), animatedTree);
            }
            Matrix4f unclipped = new Matrix4f(frameProjection).mul(rotation).mul(portal.direct.inverse());
            // ModelOffset is unused for aperture geometry. Pass the live extent even for a reused
            // capture, since TAA can change resolution without moving the camera or resizing the target.
            Vector3f offset = new Vector3f(portal.direct.pixelAligned(rootCamera, frameProjection) ? 1 : 0,
                worldViewport.width(), worldViewport.height());
            portal.directTransform = RenderSystem.getDynamicUniforms().writeTransform(
                new DynamicGpuData.Transform(aperture, inlineDepth ? INLINE_DEPTH : WHITE, offset, unclipped));
            return;
        }
        // The layer already wrote aperture depth. Only materialise a depth target once a view
        // needs scene depth. In a mixed frame seed earlier apertures from the existing layer.
        if (portalViewDepth == null && portal.foreignShaded) {
            return;
        }
        boolean first = portalViewDepth == null;
        boolean seed = first && visible.size() > 1;
        if (first) {
            portalViewDepth = targets.viewDepth(main.width, main.height);
            if (seed) {
                depthCopy.copy(portalLayer.getDepthTexture(), portalViewDepth.getDepthTexture(), main.width, main.height);
            }
        }
        camera = portal.camera;
        boolean shaped = portal.shaped();
        boolean surface = surfaceDrawn(portal);
        GpuBufferSlice contentToRoot = tableFrame || surface || portal.foreignShaded ? null
            : viewDepthTransform(portal);
        GpuBufferSlice transform = portal.affine == null
            ? transform(portal.scene.geometry().originX(), portal.scene.geometry().originY(), portal.scene.geometry().originZ())
            : RenderSystem.getDynamicUniforms().writeTransform(affineApertureView(portal));
        try (RenderPass pass = PortalPasses.open(() -> "Wormholes view depth",
            portalViewDepth.getColorTextureView(), first ? Optional.of(new Vector4f()) : Optional.empty(),
            portalViewDepth.getDepthTextureView(), first && !seed ? OptionalDouble.of(0.0) : OptionalDouble.empty())) {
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
            if (portal.foreignShaded) {
                // the shading renderer lights and fogs a view into another kind of sky as that dimension, while its post
                // effects (sky fill, haze, fog medium) are the camera's dimension's; to those the aperture is a surface
                pass.setPipeline(PortalPasses.compiled(StencilPipelines.depth(shaped), pass));
                RenderSystem.bindDefaultUniforms(pass);
                pass.setUniform("DynamicTransforms", transform);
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
        if (inlineDepth) {
            return;
        }
        if (PortalShaderScope.shaders() || !frameCurrent() || visible.isEmpty() || layerMesh == null || !directRoots && (portalLayer == null || portalViewDepth == null)) {
            return;
        }
        RenderTarget main = ClientRenderAccess.mainTarget(Minecraft.getInstance());
        if (main.getDepthTexture() == null || main.width != frameWidth || main.height != frameHeight) {
            return;
        }
        stats.phase(FramePhase.OTHER);
        stats.gpuStart();
        stats.phase(FramePhase.PASS_ENCODE);
        TextureTarget copy = targets.depthCopy(main.width, main.height, main.getDepthTexture().getFormat());
        RenderPass.RenderArea area = depthArea(main);
        depthCopy.copy(main.getDepthTexture(), copy.getDepthTexture(), area.x(), area.y(), area.width(), area.height());
        try (RenderPass pass = PortalPasses.open(() -> "Wormholes view depth publish", main.getColorTextureView(), Optional.empty(),
            main.getDepthTextureView(), OptionalDouble.empty(), area)) {
            if (directRoots) {
                pass.setPipeline(PortalPasses.compiled(StencilPipelines.DIRECT_DEPTH, pass));
                RenderSystem.bindDefaultUniforms(pass);
                pass.setUniform("Sampler1", copy.getDepthTextureView(), sampler());
                for (Portal portal : visible) {
                    pass.setUniform("DynamicTransforms", portal.directTransform);
                    pass.setUniform("Portal", portal.compositeUniform);
                    pass.setUniform("Sampler0", portal.target.getDepthTextureView(), sampler());
                    portal.apertureMesh.draw(pass);
                }
            } else {
                pass.setPipeline(PortalPasses.compiled(StencilPipelines.DEPTH_PUBLISH, pass));
                RenderSystem.bindDefaultUniforms(pass);
                pass.setUniform("Sampler0", portalLayer.getDepthTextureView(), sampler());
                pass.setUniform("Sampler1", copy.getDepthTextureView(), sampler());
                pass.setUniform("Sampler2", portalViewDepth.getDepthTextureView(), sampler());
                layerMesh.draw(pass);
            }
        }
        stats.endPhase(FramePhase.PASS_ENCODE);
        stats.gpuMark(GpuSpan.PUBLISH);
        stats.gpuStop();
        stats.endPhase(FramePhase.OTHER);
    }

    /** Map the union of full-size capture rectangles to physical pixels in the world depth buffer. */
    private RenderPass.RenderArea depthArea(RenderTarget main) {
        if (worldViewport == null) {
            return new RenderPass.RenderArea(0, 0, main.width, main.height);
        }
        int left = main.width, bottom = main.height, right = 0, top = 0;
        for (Portal portal : visible) {
            PortalViewport view = portal.viewport;
            left = Math.min(left, view.x());
            bottom = Math.min(bottom, view.y());
            right = Math.max(right, view.x() + view.width());
            top = Math.max(top, view.y() + view.height());
        }
        RenderPass.RenderArea world = worldViewport;
        PortalViewport union = new PortalViewport(left, bottom, right - left, top - bottom);
        PortalViewport scaled = union.rescale(main.width, main.height, world.width(), world.height());
        return scaled == null ? world : new RenderPass.RenderArea(world.x() + scaled.x(), world.y() + scaled.y(), scaled.width(), scaled.height());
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
     * aperture, so a view turned to suddenly already has its meshes. The view an armed crossing comes out of is warmed
     * first from the camera carried through that crossing to where it comes out, so the first frame after the swap finds
     * what it shows already built, then from that point facing the aperture, so the frames after the swap, which warm it
     * as a local view, find nothing left to build; other views rooted in the landing level are warmed from the carried
     * eye. Builds go through the same dispatch as drawn views.
     */
    private void warmUndrawnViews(Minecraft minecraft, RenderDimensions dimensions) {
        if (shadedMaterials != null || PortalStencilRenderer.instance().nested()) {
            return;
        }
        Map<ClientLevel, Vec3> eyes = new IdentityHashMap<>();
        Map<ClientLevel, OpticTransform> carriers = new IdentityHashMap<>();
        eyes.put(minecraft.level, rootCamera.pos);
        WormholesClient client = WormholesClient.instance();
        if (client != null) {
            for (TravelMessage.TravelBegin arm : client.seamlessTravel().arms()) {
                ClientLevel landing = arm.resident() ? client.seamlessTravel().residents().level(arm.levelHandle()) : null;
                if (landing != null && landing != minecraft.level) {
                    OpticTransform carrier = arm.destinationToSource().inverse();
                    Vec3d carried = carrier.point(new Vec3d(rootCamera.pos.x, rootCamera.pos.y, rootCamera.pos.z));
                    if (eyes.putIfAbsent(landing, new Vec3(carried.x(), carried.y(), carried.z())) == null) {
                        carriers.put(landing, carrier);
                    }
                }
            }
        }
        CameraRenderState previous = camera;
        try {
            for (Portal portal : portals.values()) {
                ClientLevel root = portal.scene.sourceLevel() == null ? minecraft.level : portal.scene.sourceLevel();
                Vec3 arrival = root == minecraft.level ? null : arrival(portal, eyes.get(root));
                Vec3 eye = root == minecraft.level ? eyes.get(root) : arrival != null ? arrival : arrivalSide(portal, eyes.get(root));
                if (eye == null || portal.rendered || !portal.active || portal.scene.environment() == null || portal.scene.sourceExpired()
                    || buildDemand.contains(portal) || !PortalScene.streamedRoot(portal.scene)) {
                    continue;
                }
                try {
                    portal.updateAffine();
                    if (root == minecraft.level && eye.equals(portal.blockedEye)) {
                        continue;
                    }
                    if (arrival != null && warm(portal, StreamedViewWarmup.carried(rootCamera, arrival, carriers.get(root)), dimensions, false)) {
                        continue;
                    }
                    Vec3 normal = viewNormal(portal);
                    warm(portal, arrival != null ? StreamedViewWarmup.crossing(rootCamera, eye, portal.bounds, normal)
                        : StreamedViewWarmup.facing(rootCamera, eye, portal.bounds, normal), dimensions, true);
                } catch (RuntimeException failure) {
                    fail(portal, Failure.FRAME, failure);
                }
            }
        } finally {
            camera = previous;
        }
    }

    /**
     * Selects {@code portal} from {@code facing} and queues its builds; true when it has builds to dispatch. A
     * {@code framed} camera's projection is already the aperture's window, so its own frustum culls the view in place of
     * the aperture's screen coverage.
     */
    private boolean warm(Portal portal, StreamedViewWarmup.Facing facing, RenderDimensions dimensions, boolean framed) {
        if (facing == null) {
            return false;
        }
        StreamDemand demand = selectPortal(portal, facing.camera(), new Matrix4d(), facing.projection(), null, dimensions, CLIP_DEPTH,
            false, null);
        if (demand == null) {
            return false;
        }
        portal.contentCamera = demand.contentCamera();
        portal.cullFrustum = framed ? demand.contentCamera().cullFrustum
            : demand.viewport().frustum(demand.contentCamera(), facing.projection(), dimensions.width(), dimensions.height());
        camera = portal.contentCamera;
        materialContext(portal, shadingActive ? PortalTerrainMaterials.PER_PIXEL : PortalTerrainMaterials.VANILLA);
        maintain(portal);
        return buildDemand.contains(portal);
    }

    /** Where an eye carried through a crossing comes out of this view's aperture, or null when it does not pass through it. */
    private static Vec3 arrival(Portal portal, Vec3 eye) {
        if (eye == null) {
            return null;
        }
        AperturePolygon.Plane plane = portal.sourcePlane();
        double length = Math.sqrt(plane.x() * plane.x() + plane.y() * plane.y() + plane.z() * plane.z());
        double side = portal.geometry.frontSide() ? 1.0D : -1.0D;
        double distance = plane.signedDistance(new Vec3d(eye.x, eye.y, eye.z));
        Vec3 normal = viewNormal(portal);
        return StreamedViewWarmup.arrival(eye, normal.x, normal.y, normal.z, side * distance / length, portal.bounds, WARM_NEAR * 2.0D);
    }

    /** The unit normal of this view's aperture plane, pointing to the side the view is seen from. */
    private static Vec3 viewNormal(Portal portal) {
        AperturePolygon.Plane plane = portal.sourcePlane();
        double scale = (portal.geometry.frontSide() ? 1.0D : -1.0D) / Math.sqrt(plane.x() * plane.x() + plane.y() * plane.y() + plane.z() * plane.z());
        return new Vec3(plane.x() * scale, plane.y() * scale, plane.z() * scale);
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
        return sourceCurrent(portal.scene, minecraft.level) && PortalScene.streamedRoot(portal.scene);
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
            return mergedPipelines != null && merged.use(mergedPipelines) ? WormholesClientConfig.StreamedViewPath.MERGED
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
            if (parent != null && portal.clipTo(parent, parent.plannedToRoot, toRoot).hidden()) {
                stats.endPhase(FramePhase.SELECT);
                return;
            }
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
        int childCeiling = branchCeiling(ceiling, dimensions.depth(), requestedRecursion(portal));
        if (dimensions.depth() + 1 >= childCeiling || portal.geometry.mirror() && children.of(portal.key).isEmpty()) return;
        Matrix4d childSpace = new Matrix4d(demand.contentToRoot()).mul(PortalProjection.destinationToSource(portal.scene.environment().transform()));
        RenderDimensions child = childDimensions(dimensions);
        PortalViewport childViewport = demand.viewport().rescale(dimensions.width(), dimensions.height(), child.width(), child.height());
        for (Portal candidate : nestedChildren(portal, childSpace)) {
            planTree(candidate, portal, childSpace, childViewport, child, childCeiling);
        }
    }

    /** The row of a planned projection: what its terrain, composite, feather and view depth draws read. */
    private ProjectionRow tableRow(Portal portal, int parentRow, int depth, int row, Vector3d rootEye, boolean zeroToOne) {
        StreamDemand demand = portal.plannedDemand;
        CameraRenderState content = demand.contentCamera();
        Vector4f apertureClip = portal.planParent == null ? new Vector4f(0.0f)
            : portal.clipTo(portal.planParent, portal.planParent.plannedToRoot, portal.plannedToRoot).uniform();
        Matrix4f depthToRoot = new Matrix4f(frameProjection).mul(clippedProjection(portal, content).invert());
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
            boolean shaped = portal.shaped();
            Matrix4f apertureProjection = parentRow == ProjectionTable.NO_PARENT ? new Matrix4f(frameProjection)
                : new Matrix4f(mergedRows.get(parentRow).contentProjection);
            MergedProjection projection = new MergedProjection(row, parentRow, depth, portal.viewport, clippedProjection(portal),
                new Matrix4f(camera.viewRotationMatrix), apertureProjection, apertureView(portal),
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
            if (!portal.visibleIn(selection)) {
                return false;
            }
            PortalViewport enclosing = viewport(selection.window(), dimensions.width(), dimensions.height());
            parentViewport = parentViewport == null ? enclosing : parentViewport.intersect(enclosing);
            if (parentViewport == null) {
                return false;
            }
        }
        StreamDemand demand;
        if (directRoots && dimensions.depth() == 0) {
            demand = portal.plannedDemand;
        } else if (tableFrame) {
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
        if (directRoots && dimensions.depth() == 0 && portal.direct.reuse()) {
            portal.target = portal.direct.target();
            portal.rendered = true;
            camera = portal.camera;
            return true;
        }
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
        Vec3d center = geometry.planeCenter();
        Frame frame = geometry.frame();
        return content.mul(PortalProjection.matrix(Similarity.between(frame, center, frame, center, scale)));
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

    /**
     * Whether content drawn with this camera has mirrored winding: through a reflecting portal chain, or with a reflected
     * root camera such as a view nested in a mirror's stencil layer, where the streamed scope draws with the default front face.
     */
    static boolean reflected(CameraRenderState contentCamera) {
        return contentCamera.viewRotationMatrix.determinant3x3() < 0;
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

    private void compositeDirect(RenderPass pass) {
        // Direct roots share a full-size scratch target and the same unclipped Portal block.
        // Coatings switch pipelines, so only consecutive plain apertures can keep the bindings.
        TextureTarget bound = null;
        for (Portal portal : visible) {
            if (portal.target == null || portal.apertureMesh == null) {
                continue;
            }
            if (!portal.scene.coating().isNone(portal.scene.geometry().mirror())) {
                composite(portal, null, pass, null);
                bound = null;
                continue;
            }
            if (bound != portal.target) {
                bound = portal.target;
                pass.setPipeline(pipelines.direct(pass));
                RenderSystem.bindDefaultUniforms(pass);
                pass.setUniform("Portal", portal.compositeUniform);
                pass.setUniform("Sampler0", bound.getColorTextureView(), sampler());
                pass.setUniform("Sampler1", bound.getDepthTextureView(), sampler());
            }
            pass.setUniform("DynamicTransforms", portal.directTransform);
            drawAperture(portal, pass);
        }
    }

    private void drawAperture(Portal portal, RenderPass pass) {
        portal.apertureMesh.draw(pass);
        if (portal.lastDrawFrame == preparedFrame) {
            portal.lastCompositeFrame = preparedFrame;
        }
    }

    /** The child already resolved its clip plane before drawing. Upload it before opening the parent pass. */
    private static void prepareParentClip(Portal portal, Portal parent) {
        PortalParentClip plane = portal.clip;
        if (portal.parentClip != null && (portal.uploadedClip != plane
            || portal.parentClipWidth != parent.target.width || portal.parentClipHeight != parent.target.height)) {
            portal.parentClip.close();
            portal.parentClip = null;
        }
        if (portal.parentClip == null) {
            portal.uploadedClip = plane;
            portal.parentClipWidth = parent.target.width;
            portal.parentClipHeight = parent.target.height;
            portal.parentClip = uniform(plane.uniform(),
                new PortalViewport(0, 0, parent.target.width, parent.target.height), StreamedShading.SHADE_VANILLA, 1.0f);
        }
    }

    private void composite(Portal portal, Portal parent, RenderPass pass, GpuBufferSlice motion) {
        boolean surface = surfaceDrawn(portal);
        if (portal.target == null && !surface || portal.apertureMesh == null) {
            return;
        }
        camera = portal.camera;
        boolean shaped = portal.shaped();
        if (tableFrame) {
            compositeFromTable(portal, shaped, pass);
            return;
        }
        pass.setPipeline(portal.directTransform != null ? pipelines.direct(pass)
            : surface ? pipelines.surface(shaped, pass) : motion != null ? pipelines.motion(shaped, pass)
            : shaped ? pipelines.compositeShape(pass) : pipelines.composite(pass));
        RenderSystem.bindDefaultUniforms(pass);
        GpuBufferSlice transform = portal.directTransform != null ? portal.directTransform : portal.affine == null
            ? transform(portal.scene.geometry().originX(), portal.scene.geometry().originY(), portal.scene.geometry().originZ())
            : RenderSystem.getDynamicUniforms().writeTransform(affineApertureView(portal));
        pass.setUniform("DynamicTransforms", transform);
        GpuBuffer clip = parent == null ? portal.compositeUniform : portal.parentClip;
        pass.setUniform("Portal", clip);
        if (surface) {
            portal.surface.bind(pass);
            stats.surfaceDraw();
        } else {
            pass.setUniform("Sampler0", portal.target.getColorTextureView(), sampler());
            if (portal.directTransform != null || motion != null) {
                pass.setUniform("Sampler1", portal.target.getDepthTextureView(), sampler());
            }
            if (motion != null) {
                pass.setUniform("ViewDepth", motion);
            }
        }
        drawAperture(portal, pass);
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
        drawAperture(portal, pass);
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
        if (portal.original != null) {
            return;
        }
        int cameraSectionX = camera.blockPos.getX() >> 4;
        int cameraSectionY = camera.blockPos.getY() >> 4;
        int cameraSectionZ = camera.blockPos.getZ() >> 4;
        long cameraSection = SectionPos.asLong(cameraSectionX, cameraSectionY, cameraSectionZ);
        if (portal.cameraSection != cameraSection) {
            portal.cameraSection = cameraSection;
            releaseBeyondReach(portal);
            readmitEvicted(portal);
        }
        long content = portal.scene.contentRevision();
        if (portal.scannedScene != portal.scene || portal.scannedContent != content || portal.scannedResidency != portal.residency) {
            for (LongIterator iterator = portal.scene.sectionKeys().iterator(); iterator.hasNext();) {
                long key = iterator.nextLong();
                if (!portal.sections.containsKey(key) && !portal.building.contains(key) && !portal.evicted.contains(key) && !portal.dirty.contains(key)) {
                    markDirty(portal, key, false);
                }
            }
            LongIterator existing = portal.sections.keySet().iterator();
            while (existing.hasNext()) {
                long key = existing.nextLong();
                if (portal.scene.revision(key) < 0 && !portal.scene.refreshing(key)) {
                    closeSection(portal.sections.get(key));
                    existing.remove();
                    portal.held.remove(key);
                    portal.orderDirty = true;
                    portal.sectionsVersion++;
                }
            }
            portal.scannedScene = portal.scene;
            portal.scannedContent = content;
            portal.scannedResidency = portal.residency;
        }
        if (selectNextSection(portal) || !portal.cheap.isEmpty()) {
            buildDemand.add(portal);
        }
    }

    /**
     * Takes up to {@link #BUILD_SLOTS} visible rebuilds in queue order and the {@link #BUILD_SLOTS} nearest visible first
     * builds, so a frame can fill every slot without looking again. Nothing is looked at while every compile slot is
     * taken, and each walk stops once it has what the slots can take.
     */
    private boolean selectNextSection(Portal portal) {
        LongArrayList resident = portal.residentQueue;
        LongArrayList initial = portal.initialQueue;
        resident.clear();
        initial.clear();
        portal.residentTruncated = false;
        portal.initialTruncated = false;
        if (pendingBuilds >= BUILD_SLOTS) {
            portal.residentTruncated = !portal.rebuilds.isEmpty();
            portal.initialTruncated = !portal.firstBuilds.isEmpty();
            return pickNextSection(portal);
        }
        LongArrayList moved = selectionMoved;
        moved.clear();
        for (LongIterator iterator = portal.rebuilds.iterator(); iterator.hasNext();) {
            long key = iterator.nextLong();
            if (resident.size() == BUILD_SLOTS) {
                portal.residentTruncated = true;
                break;
            }
            if (!buildable(portal, key, moved)) {
                continue;
            }
            if (!portal.sections.containsKey(key)) {
                moved.add(key);
            } else if (withinReach(portal, key) && visibleSection(portal, key)) {
                resident.add(key);
            }
        }
        settleMoved(portal, moved);
        portal.firstBuilds.nearest(SectionPos.x(portal.cameraSection), SectionPos.y(portal.cameraSection), SectionPos.z(portal.cameraSection),
            (int x, int z, int minY, int maxY) -> visibleColumn(portal, x, z, minY, maxY), (long key, boolean columnVisible) -> {
            if (initial.size() == BUILD_SLOTS) {
                portal.initialTruncated = true;
                return false;
            }
            int ring = Math.max(Math.abs(SectionPos.x(key) - SectionPos.x(portal.cameraSection)),
                Math.abs(SectionPos.z(key) - SectionPos.z(portal.cameraSection)));
            if (ring > reachSections) {
                return false;
            }
            if (!buildable(portal, key, moved)) {
                return true;
            }
            if (portal.sections.containsKey(key)) {
                moved.add(key);
            } else if (columnVisible && visibleSection(portal, key)) {
                initial.add(key);
            }
            return true;
        });
        settleMoved(portal, moved);
        return pickNextSection(portal);
    }

    /** False for a section that cannot be built now; one the scene dropped for good is queued in {@code dropped} to leave. */
    private static boolean buildable(Portal portal, long key, LongArrayList dropped) {
        if (portal.scene.revision(key) < 0) {
            if (!portal.scene.refreshing(key)) {
                dropped.add(key);
            }
            return false;
        }
        if (!portal.dirty.contains(key)) {
            dropped.add(key);
            return false;
        }
        return !portal.building.contains(key);
    }

    /** Files the sections a walk met in the wrong queue, or dropped from the scene, where they now belong. */
    private void settleMoved(Portal portal, LongArrayList moved) {
        for (int index = 0; index < moved.size(); index++) {
            long key = moved.getLong(index);
            if (portal.scene.revision(key) < 0 || !portal.dirty.contains(key)) {
                clearDirty(portal, key);
            } else {
                markDirty(portal, key, false);
            }
        }
        moved.clear();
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
                if (pendingBuilds >= BUILD_SLOTS) {
                    dispatchCheap(deadline);
                    return;
                }
                boolean resident = residentBuilds < 3;
                Portal portal = nextBuildPortal(resident);
                if (portal == null) {
                    resident = !resident;
                    portal = nextBuildPortal(resident);
                }
                if (portal == null) {
                    dispatchCheap(deadline);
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

    private Portal nextBuildPortal(boolean resident) {
        int start = 0;
        for (int index = 0; index < buildDemand.size(); index++) {
            if (buildDemand.get(index).key == lastBuildPortal) {
                start = index + 1;
                break;
            }
        }
        for (int checked = 0; checked < buildDemand.size(); checked++) {
            Portal portal = buildDemand.get((start + checked) % buildDemand.size());
            if (portal.active && (resident ? portal.hasResidentBuild : portal.hasInitialBuild)) {
                return portal;
            }
        }
        return null;
    }

    /**
     * Installs the dirty sections that need no compile slot, empty ones and those with a reusable mesh, until none is
     * left or the deadline passes. A section that stopped being cheap stays dirty for a slot.
     */
    private void dispatchCheap(long deadline) {
        for (int index = 0; index < buildDemand.size(); index++) {
            Portal portal = buildDemand.get(index);
            if (!portal.active) {
                continue;
            }
            camera = portal.contentCamera;
            while (!portal.cheap.isEmpty()) {
                if (System.nanoTime() >= deadline) {
                    return;
                }
                long key = portal.cheap.removeFirstLong();
                if (!portal.dirty.contains(key) || portal.building.contains(key) || portal.scene.revision(key) < 0
                    || !portal.scene.empty(key) && !(reusableMesh(portal, key) && visibleSection(portal, key))) {
                    continue;
                }
                try {
                    schedule(portal, key);
                } catch (RuntimeException failure) {
                    portal.contentFailureSection = key;
                    fail(portal, Failure.CONTENT, failure);
                    break;
                }
            }
        }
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
            clearDirty(portal, key);
            portal.held.remove(key);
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
        boolean cutout = cutoutLeaves;
        PortalTerrainMaterials materials = portal.materials;
        clearDirty(portal, key);
        portal.building.add(key);
        pendingBuilds++;
        residentBuilds = portal.sections.containsKey(key) ? Math.min(3, residentBuilds + 1) : 0;
        lastBuildPortal = portal.key;
        CompletableFuture.supplyAsync(() -> PortalSectionMesh.compile(key, world, blockModels, fluidModels, colors, smoothLighting,
            cutout, materials), compiler)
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
            markDirty(portal, key, false);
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
            sectionBuildFailed(portal, key, revision, cause);
            return;
        }
        try (mesh) {
            Section section = new Section(key, revision);
            section.animated = mesh.animatedSprites();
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
            held(portal, section);
            if (currentRevision == revision && !portal.dirty.contains(key)) {
                section.identity = identity;
            }
        } catch (GpuOutOfMemoryException refused) {
            refusedAtBytes = gpuBytes;
            refusedThisFrame = true;
            trimmedBytes = 0L;
            release(portal, key);
        } catch (RuntimeException uploadFailure) {
            Section partial = portal.sections.remove(key);
            if (partial != null) {
                closeSection(partial);
            }
            sectionBuildFailed(portal, key, revision, uploadFailure);
        }
    }

    /**
     * Contains a section that failed to mesh or upload: the view keeps the mesh it showed, or an empty section where it
     * had none, and builds the section again once its content changes. The rest of the view is untouched.
     */
    private void sectionBuildFailed(Portal portal, long key, long revision, Throwable failure) {
        sectionBuildFailures++;
        long now = System.nanoTime();
        if (sectionBuildFailures == 1L || now - lastSectionFailureLog >= SECTION_FAILURE_LOG_NANOS) {
            lastSectionFailureLog = now;
            LOGGER.error("Native portal {} section [{}, {}, {}] failed to build; it is built again when its content changes ({} section build failures)",
                portal.key, SectionPos.x(key), SectionPos.y(key), SectionPos.z(key), sectionBuildFailures, failure);
        }
        clearDirty(portal, key);
        if (!portal.sections.containsKey(key)) {
            portal.sections.put(key, new Section(key, revision));
            portal.held.remove(key);
            portal.orderDirty = true;
            portal.sectionsVersion++;
        }
    }

    /** Section meshes or caps that failed to build since the client started; each was contained to its section. */
    public long sectionBuildFailures() {
        return sectionBuildFailures;
    }

    /**
     * Trims the view meshes as {@link MeshBudget#trim} decides: retained meshes go first, then, only under a refusal the
     * device enforced, resident meshes farthest from their view's camera, until use is back to seven eighths. Over the
     * device allocator's own estimate no resident section goes. A refusal holds until {@link MeshBudget#ceiling}
     * releases it. Sections without mesh bytes free nothing and are never evicted.
     */
    private void trim() {
        memory = GpuMemoryBudget.device();
        refusedAtBytes = MeshBudget.ceiling(gpuBytes, refusedAtBytes, trimmedBytes);
        MeshBudget.Trim trim = MeshBudget.trim(gpuBytes, refusedAtBytes, refusedThisFrame, deviceUsage(), deviceBudget());
        refusedThisFrame = false;
        if (trim != null) {
            evict(trim);
        }
        trimmedBytes = refusedAtBytes > 0L ? gpuBytes : 0L;
    }

    /** Evicts retained meshes, then, where {@code trim} allows, resident ones farthest first, down to its target. */
    private void evict(MeshBudget.Trim trim) {
        long usage = trim.usage();
        long target = trim.target();
        while (usage > target && !retainedMeshes.isEmpty()) {
            long before = gpuBytes;
            evictRetainedMesh();
            usage -= before - gpuBytes;
        }
        long overflow = usage - target;
        if (overflow <= 0L || !trim.residents()) {
            return;
        }
        List<Portal> owners = new ArrayList<>();
        LongArrayList keys = new LongArrayList();
        DoubleArrayList distances = new DoubleArrayList();
        LongArrayList bytes = new LongArrayList();
        for (Portal portal : portals.values()) {
            if (portal.held.isEmpty()) {
                continue;
            }
            long[] offered = {0L};
            portal.held.farthest(eyeSectionX(portal), eyeSectionY(portal), eyeSectionZ(portal), (long key) -> {
                Section section = portal.sections.get(key);
                long size = section == null ? 0L : meshBytes(section);
                if (size == 0L) {
                    portal.held.remove(key);
                    return true;
                }
                owners.add(portal);
                keys.add(key);
                distances.add(distance(key, portal));
                bytes.add(size);
                offered[0] += size;
                return offered[0] < overflow;
            });
        }
        for (int index : MeshBudget.evictions(distances.toDoubleArray(), bytes.toLongArray(), usage, target)) {
            Portal owner = owners.get(index);
            long key = keys.getLong(index);
            release(owner, key);
            clearDirty(owner, key);
            owner.evicted.add(key);
            evictedSections++;
        }
    }

    private long deviceUsage() {
        return memory == null ? 0L : memory.usage();
    }

    private long deviceBudget() {
        return memory == null ? 0L : memory.budget();
    }

    private boolean underPressure() {
        return MeshBudget.trim(gpuBytes, refusedAtBytes, false, deviceUsage(), deviceBudget()) != null;
    }

    /** Drops a resident section's mesh; the section stays dirty so it is built again once wanted. */
    private void release(Portal portal, long key) {
        Section section = portal.sections.remove(key);
        portal.held.remove(key);
        portal.orderDirty = true;
        portal.sectionsVersion++;
        if (section != null) {
            closeSection(section);
        }
        if (portal.scene.revision(key) >= 0L) {
            markDirty(portal, key, false);
        }
    }

    /**
     * Releases the meshes of sections more than two sections beyond the view's reach, which no view camera this close
     * can show; the two-section margin keeps a camera moving along the edge from releasing and rebuilding the same ones.
     */
    private void releaseBeyondReach(Portal portal) {
        int x = eyeSectionX(portal);
        int z = eyeSectionZ(portal);
        long limit = (long) (reachSections + 2) * (reachSections + 2);
        LongArrayList beyond = selectionMoved;
        beyond.clear();
        portal.held.farthest(x, eyeSectionY(portal), z, (long key) -> {
            long dx = SectionPos.x(key) - x;
            long dz = SectionPos.z(key) - z;
            if (dx * dx + dz * dz <= limit) {
                return false;
            }
            beyond.add(key);
            return true;
        });
        for (int index = 0; index < beyond.size(); index++) {
            release(portal, beyond.getLong(index));
        }
        beyond.clear();
    }

    /** Whether a section lies within the view's reach of the camera section, measured between section columns. */
    private boolean withinReach(Portal portal, long key) {
        long dx = SectionPos.x(key) - SectionPos.x(portal.cameraSection);
        long dz = SectionPos.z(key) - SectionPos.z(portal.cameraSection);
        return dx * dx + dz * dz <= (long) reachSections * reachSections;
    }

    private static long meshBytes(Section section) {
        long bytes = 0L;
        for (PortalGpuMesh mesh : section.layers.values()) {
            bytes += mesh.bytes();
        }
        return bytes;
    }

    private Vec3 eye(Portal portal) {
        return (portal.contentCamera == null ? rootCamera : portal.contentCamera).pos;
    }

    private int eyeSectionX(Portal portal) {
        return SectionPos.blockToSectionCoord(eye(portal).x);
    }

    private int eyeSectionY(Portal portal) {
        return SectionPos.blockToSectionCoord(eye(portal).y);
    }

    private int eyeSectionZ(Portal portal) {
        return SectionPos.blockToSectionCoord(eye(portal).z);
    }


    /**
     * After the camera moves, evicted sections come back nearest first, only where they would not be the first evicted
     * again, and go straight back to the build queue.
     */
    private void readmitEvicted(Portal portal) {
        if (portal.evicted.isEmpty()) {
            return;
        }
        double[] farthest = {0.0D};
        portal.held.farthest(eyeSectionX(portal), eyeSectionY(portal), eyeSectionZ(portal), (long key) -> {
            farthest[0] = distance(key, portal);
            return false;
        });
        double horizon = refusedAtBytes == 0L ? Double.POSITIVE_INFINITY : MeshBudget.readmitHorizon(farthest[0], gpuBytes, refusedAtBytes);
        Vec3 eye = eye(portal);
        portal.evicted.nearest(eyeSectionX(portal), eyeSectionY(portal), eyeSectionZ(portal), (long key) -> {
            double x = (SectionPos.x(key) << 4) + 8.0 - eye.x;
            double z = (SectionPos.z(key) << 4) + 8.0 - eye.z;
            if (x * x + z * z >= horizon) {
                return false;
            }
            if (distance(key, portal) < horizon) {
                portal.evicted.remove(key);
                if (portal.scene.revision(key) >= 0L) {
                    markDirty(portal, key, false);
                }
            }
            return true;
        });
    }

    private double distance(long key) {
        double x = (SectionPos.x(key) << 4) + 8.0 - camera.pos.x;
        double y = (SectionPos.y(key) << 4) + 8.0 - camera.pos.y;
        double z = (SectionPos.z(key) << 4) + 8.0 - camera.pos.z;
        return x * x + y * y + z * z;
    }

    private double distance(long key, Portal portal) {
        Vec3 eye = (portal.contentCamera == null ? rootCamera : portal.contentCamera).pos;
        double x = (SectionPos.x(key) << 4) + 8.0 - eye.x;
        double y = (SectionPos.y(key) << 4) + 8.0 - eye.y;
        double z = (SectionPos.z(key) << 4) + 8.0 - eye.z;
        return x * x + y * y + z * z;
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
        boolean reflected = reflected(portal.contentCamera);
        stats.phase(FramePhase.FEATURES);
        PipelineCache featurePipelines = pipelines.features(reflected);
        PipelineCache previousPipelines = featurePipelines == null ? null : RenderSystem.setCurrentPipelineCache(featurePipelines);
        PortalFeatureRenderer features = targets.features(dimensions.depth());
        stats.endPhase(FramePhase.FEATURES);
        try (PortalLightmapScope lightmap = new PortalLightmapScope(portal.environment.lightmap())) {
            stats.phase(FramePhase.FEATURES);
            features.prepare(portal.scene, camera, portal.cullFrustum);
            animatedTree |= features.animated();
            stats.endPhase(FramePhase.FEATURES);
            stats.phase(FramePhase.PASS_ENCODE);
            if (portal.skyKind == StreamedShading.SKY_NONE) {
                clearDestinationSky(portal, dimensions, projectionType);
            }
            stats.endPhase(FramePhase.PASS_ENCODE);
            drawDestination(portal, dimensions, features, featurePipelines, previousPipelines, projectionType);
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
        for (Portal portal : children.of(parentKey)) {
            if (!streamedChild(portal.scene.geometry(), parentKey, depth, ceiling, nativeChildren.contains(portal.key))
                || !portal.active || !sourceCurrent(portal.scene, home) || portal.scene.environment() == null || !streamedGeometry(portal)) {
                continue;
            }
            portal.updateAffine();
            if (toRoot.equals(new Matrix4d()) && selection.camera().exit() != null
                && !portal.visibleIn(selection.camera())) {
                continue;
            }
            RenderDimensions dimensions = new RenderDimensions(selection.width(), selection.height(), depth);
            StreamDemand demand = selectPortal(portal, root, toRoot, projection, parentViewport, dimensions, clipDepth, false, null);
            if (demand == null) {
                continue;
            }
            cameras.add(meshCamera(portal));
            collectStreamedCameras(portal.key, home, depth + 1, branchCeiling(ceiling, depth, requestedRecursion(portal)),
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
        CameraRenderState camera = transformedCamera(root, toRoot, projection);
        // Direct selection, the fallback renderer and residency can ask about the same
        // opening. A wall blocks every lens at this eye, only for this frame and pose.
        if (dimensions.depth() == 0 && camera.pos.equals(portal.blockedEye)) {
            return null;
        }
        Vec3d eye = new Vec3d(camera.pos.x, camera.pos.y, camera.pos.z);
        double eyeDistance = portal.sourcePlane().signedDistance(eye);
        if ((portal.geometry.frontSide() ? eyeDistance <= 0.0D : eyeDistance >= 0.0D) || !visiblePortal(portal, eye, camera)) {
            return null;
        }
        if (ProjectionOcclusion.hidden(portal.scene, eye, portal.bounds, dimensions.depth())) {
            portal.blockedEye = camera.pos;
            return null;
        }
        Matrix4d viewProjection = new Matrix4d(projection).mul(new Matrix4d(camera.viewRotationMatrix))
            .translate(-camera.pos.x, -camera.pos.y, -camera.pos.z);
        Matrix4d apertureTransform = portal.affine == null ? viewProjection : new Matrix4d(viewProjection).mul(portal.affine.meshToSource());
        boolean zeroToOne = clipDepth.getAsBoolean();
        PortalViewport viewport = PortalViewport.coverage(portal.renderAperture(), apertureTransform, dimensions.width(), dimensions.height(),
            zeroToOne, 16);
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
        Matrix4d contentToRoot = contentSpace(portal, toRoot);
        CameraRenderState contentCamera = contentToRoot.equals(toRoot) ? camera : transformedCamera(root, contentToRoot, projection);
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
        drawShaded(portal, shaderCamera, dimensions, null);
    }

    /** One view's pack frame; with {@code shadows}, through its destination dimension's pipeline with that shadow pass. */
    private void drawShaded(Portal portal, PortalShaderCamera shaderCamera, RenderDimensions dimensions, IrisMeshFrame.Shadows shadows) {
        camera = portal.contentCamera;
        GpuBufferSlice previousProjection = RenderSystem.getProjectionMatrixBuffer();
        GpuBufferSlice previousFog = RenderSystem.getShaderFog();
        ProjectionType projectionType = RenderSystem.getProjectionType();
        boolean reflected = reflected(portal.contentCamera);
        PipelineCache featurePipelines = pipelines.features(reflected);
        PipelineCache previousPipelines = featurePipelines == null ? null : RenderSystem.setCurrentPipelineCache(featurePipelines);
        PortalFeatureRenderer features = targets.features(dimensions.depth());
        IrisMeshFrame.View view = new IrisMeshFrame.View(meshCamera(portal), shaderCamera.getViewRotationMatrix(new Matrix4f()), frameProjection,
            portal.environment.fogData().color, PortalProjection.clipDistance(frameProjection, camera.viewRotationMatrix, cameraPlane(portal)),
            rootCamera.cameraEntityPartialTicks);
        try (PortalTextureScope textures = PortalTextureScope.capture();
             PortalFramebufferScope framebuffer = PortalFramebufferScope.capture();
             PortalLightmapScope lightmap = new PortalLightmapScope(portal.environment.lightmap());
             IrisDestinationWorld.Scope world = shadows == null ? null
                 : IrisDestinationWorld.open(portal.scene.environment(), shaderCamera.position(), portal.environment.fogData());
             IrisMeshFrame frame = shadows == null ? IrisMeshFrame.open(view) : IrisMeshFrame.openDimension(view, shadows)) {
            RenderSystem.setProjectionMatrix(targets.projection(dimensions.depth()).getBuffer(frameProjection), projectionType);
            RenderSystem.setShaderFog(portal.environment.fogBuffer());
            frame.sky(() -> portal.environment.renderSky(portal.fullWorld() ? targets.travelSky(portal.key) : targets.sky(dimensions.depth()), portal.target));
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
                if (mesh == null || section.failed) {
                    continue;
                }
                if (section.transform == null) {
                    section.transform = RenderSystem.getDynamicUniforms().writeTransform(shaderTerrainTransform(camera, section.key));
                }
                pass.setUniform("DynamicTransforms", section.transform);
                if (!drawSection(portal, section, mesh, pass)) {
                    continue;
                }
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

    private static Matrix4f apertureView(Portal portal) {
        CameraRenderState view = portal.camera;
        if (portal.affine != null) {
            return PortalProjection.apertureView(view.viewRotationMatrix, view.pos, portal.affine.meshToSource());
        }
        ApertureDescriptor geometry = portal.scene.geometry();
        return new Matrix4f(view.viewRotationMatrix).translate((float) (geometry.originX() - view.pos.x),
            (float) (geometry.originY() - view.pos.y), (float) (geometry.originZ() - view.pos.z));
    }

    private static PortalTerrainMaterials shadedMaterials() {
        if (!PortalShaderScope.shaders() || !IrisMeshFrame.available()
            || !PortalStencilRenderer.instance().deferredActive() && !packFrames()) {
            return null;
        }
        return IrisMeshMaterials.current();
    }

    /** Whether the views of this frame are pack frames of their destination dimension, drawn after the camera's frame. */
    private static boolean packFrames() {
        return packViews && !PortalStencilRenderer.instance().active();
    }

    /**
     * Draws the frame's pack-shaded views once the camera's frame is final: the camera's image is put aside, each view
     * runs a frame of its destination dimension's pipeline in the main target, is copied into its view target and
     * composited into the portal layer, and the camera's image comes back for the layer to composite onto.
     */
    private void renderPackViews(RenderTarget main) {
        boolean previousDrawing = drawingShaded;
        drawingShaded = true;
        TextureTarget scene = targets.scene(main);
        CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
        encoder.copyTextureToTexture(main.getColorTexture(), scene.getColorTexture(), 0, 0, 0, 0, 0, main.width, main.height);
        depthCopy.copy(main.getDepthTexture(), scene.getDepthTexture(), main.width, main.height);
        try {
            RenderDimensions dimensions = new RenderDimensions(frameWidth, frameHeight, 0);
            for (Portal portal : shaded) {
                if (!sourceCurrent(portal.scene, frameLevel) || !portal.active || portal.apertureMesh == null || portal.environment == null
                    || portal.target == null) {
                    packViewSkips++;
                    continue;
                }
                try {
                    if (drawPackView(portal, main, encoder, dimensions)) {
                        packViewFrames++;
                    } else {
                        packViewSkips++;
                    }
                } catch (RuntimeException failure) {
                    fail(portal, Failure.FRAME, failure);
                }
            }
        } finally {
            shaded.clear();
            encoder.copyTextureToTexture(scene.getColorTexture(), main.getColorTexture(), 0, 0, 0, 0, 0, main.width, main.height);
            depthCopy.copy(scene.getDepthTexture(), main.getDepthTexture(), main.width, main.height);
            drawingShaded = previousDrawing;
            camera = rootCamera;
        }
    }

    /** False when the view's destination pipeline is not ready this frame and nothing was drawn. */
    private boolean drawPackView(Portal portal, RenderTarget main, CommandEncoder encoder, RenderDimensions dimensions) {
        if (!IrisDimensionPipelines.prepare(meshCamera(portal))) {
            return false;
        }
        if (portal.target.getColorTexture().getFormat() != main.getColorTexture().getFormat()) {
            throw new IllegalStateException("Pack view target " + portal.target.getColorTexture().getFormat()
                + " does not match the main target " + main.getColorTexture().getFormat());
        }
        PortalShaderCamera shaderCamera = new PortalShaderCamera(portal.scene.environment(), portal.contentCamera);
        Camera levelCamera = Minecraft.getInstance().gameRenderer.mainCamera();
        CameraRenderState levelState = rootCamera;
        IrisMeshFrame.Shadows shadows = new IrisMeshFrame.Shadows() {
            @Override
            public Camera camera() {
                return levelCamera;
            }

            @Override
            public CameraRenderState state() {
                return levelState;
            }

            @Override
            public void draw(IrisMeshFrame frame, Matrix4fc modelView, Matrix4fc projection, double cameraX, double cameraY, double cameraZ) {
                drawShadowCasters(portal, frame, modelView, projection);
            }
        };
        PortalStencilRenderer stencil = PortalStencilRenderer.instance();
        Camera previousCamera = stencil.shadedCamera(shaderCamera);
        try {
            drawShaded(portal, shaderCamera, dimensions, shadows);
        } finally {
            stencil.shadedCamera(previousCamera);
        }
        encoder.copyTextureToTexture(main.getColorTexture(), portal.target.getColorTexture(), 0, 0, 0, 0, 0, main.width, main.height);
        if (portalLayer == null) {
            portalLayer = targets.layer(main.width, main.height);
            try (RenderPass clear = PortalPasses.open(() -> "Wormholes portal layer clear",
                portalLayer.getColorTextureView(), Optional.of(new Vector4f(0.0f)), portalLayer.getDepthTextureView(), OptionalDouble.of(0.0))) {
            }
        }
        visible.add(portal);
        try (RenderPass pass = PortalPasses.open(() -> "Wormholes aperture layer",
            portalLayer.getColorTextureView(), Optional.empty(), portalLayer.getDepthTextureView(), OptionalDouble.empty())) {
            composite(portal, null, pass, null);
        }
        return true;
    }

    /**
     * The view's route meshes as casters of its destination's shadow map. The pack places the view's geometry at
     * {@code R^-1 (p - c)} from the shader camera, for the content camera {@code c} and the rotation {@code R} the shader
     * camera's view carries over the content camera's, and the shadow pass reads them in the same frame.
     */
    private void drawShadowCasters(Portal portal, IrisMeshFrame frame, Matrix4fc modelView, Matrix4fc projection) {
        Matrix4f toShader = new Matrix4f(modelView).mul(PortalProjection.rotation(portal.scene.environment().transform()).invert());
        Vec3 content = portal.contentCamera.pos;
        casterCut(portal, frame, toShader, content);
        GpuBufferSlice previousProjection = RenderSystem.getProjectionMatrixBuffer();
        ProjectionType previousType = RenderSystem.getProjectionType();
        RenderSystem.setProjectionMatrix(targets.shadowProjection().getBuffer(new Matrix4f(projection)), ProjectionType.ORTHOGRAPHIC);
        boolean reflected = reflected(portal.contentCamera);
        try (RenderPass pass = shadedPass()) {
            for (ChunkSectionLayer layer : ChunkSectionLayer.values()) {
                CompiledRenderPipeline pipeline = frame.terrain(layer, reflected);
                try {
                    if (pipeline == null) {
                        continue;
                    }
                    pass.setPipeline(pipeline);
                    RenderSystem.bindDefaultUniforms(pass);
                    pass.setUniform("Sampler0", Minecraft.getInstance().getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).textureView(),
                        IrisMeshFrame.terrainSampler(anisotropy));
                    pass.setUniform("Sampler2", portal.environment.lightmap(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
                    for (Section section : portal.stream().sections.values()) {
                        PortalGpuMesh mesh = section.layers.get(layer);
                        if (mesh == null || section.failed) {
                            continue;
                        }
                        Matrix4f sectionView = new Matrix4f(toShader).translate((float) ((SectionPos.x(section.key) << 4) - content.x),
                            (float) ((SectionPos.y(section.key) << 4) - content.y), (float) ((SectionPos.z(section.key) << 4) - content.z));
                        pass.setUniform("DynamicTransforms", RenderSystem.getDynamicUniforms().writeTransform(
                            new DynamicGpuData.Transform(sectionView, WHITE, new Vector3f(), IDENTITY_TEXTURE)));
                        drawSection(portal, section, mesh, pass);
                    }
                } finally {
                    frame.endTerrain();
                }
            }
        } finally {
            RenderSystem.setProjectionMatrix(previousProjection, previousType);
        }
    }

    /**
     * What the view's cut leaves out of its destination's shadow map: the far side of the plane inside the blocks it caps,
     * measured from the content camera {@code content} that {@code toShader} places the casters around.
     */
    private void casterCut(Portal portal, IrisMeshFrame frame, Matrix4fc toShader, Vec3 content) {
        Vector4f keep = new Vector4f(cameraPlane(portal)).negate();
        PortalCut cut = portal.cut;
        if (cut == null) {
            frame.casterCut(new Matrix4f(toShader).invert(), keep, new Vector4f(), new Vector3f(), new Vector3f(), 0.0f);
            return;
        }
        Vector4f plane = new Vector4f((float) cut.nx(), (float) cut.ny(), (float) cut.nz(),
            (float) (cut.w() + cut.nx() * content.x + cut.ny() * content.y + cut.nz() * content.z - PortalCut.OFFSET));
        Vector3f min = new Vector3f((float) (cut.minX() - 0.5D - content.x), (float) (cut.minY() - 0.5D - content.y),
            (float) (cut.minZ() - 0.5D - content.z));
        Vector3f max = new Vector3f((float) (cut.maxX() + 0.5D - content.x), (float) (cut.maxY() + 0.5D - content.y),
            (float) (cut.maxZ() + 0.5D - content.z));
        float reach = (float) (0.5D * (Math.abs(cut.nx()) + Math.abs(cut.ny()) + Math.abs(cut.nz())));
        frame.casterCut(new Matrix4f(toShader).invert(), keep, plane, min, max, reach);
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
        materialResets++;
        portal.restoreSequence = 0L;
        for (Section section : portal.sections.values()) {
            if (!retainMesh(portal, section)) {
                closeSection(section);
            }
        }
        portal.materials = materials;
        portal.sections.clear();
        portal.held.clear();
        closeCaps(portal);
        portal.sortedSections.clear();
        portal.drawSections.clear();
        portal.orderDirty = true;
        portal.sectionsVersion++;
        portal.evicted.clear();
        for (LongIterator sections = portal.scene.sectionKeys().iterator(); sections.hasNext();) {
            markDirty(portal, sections.nextLong(), false);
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
        portal.translucentSections.clear();
        for (Section section : portal.sections.values()) {
            if (!section.layers.isEmpty() && section.layers.get(ChunkSectionLayer.TRANSLUCENT) != null) {
                portal.translucentSections.add(section);
            }
        }
        for (Cap cap : portal.caps.values()) {
            Section section = cap.section();
            PortalGpuMesh solid = drawable(section.layers.get(ChunkSectionLayer.SOLID));
            PortalGpuMesh cutout = drawable(section.layers.get(ChunkSectionLayer.CUTOUT));
            if (solid != null || cutout != null) {
                stable.add(new MergedProjection.StableSection(section.key, solid, cutout));
            }
            if (section.layers.get(ChunkSectionLayer.TRANSLUCENT) != null) {
                portal.translucentSections.add(section);
            }
        }
        portal.stableSections = List.copyOf(stable);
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
        portal.target = portal.fullWorld() ? targets.travel(portal.key, dimensions.width(), dimensions.height())
            : targets.scratch(dimensions.depth(), dimensions.width(), dimensions.height());
        Portal stream = portal.stream();
        materialContext(stream, shadedMaterials != null ? shadedMaterials : shadingActive ? PortalTerrainMaterials.PER_PIXEL : PortalTerrainMaterials.VANILLA);
        stats.phase(FramePhase.BUILDS);
        restoreRetainedMeshes(stream);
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
        prepareShading(portal, dimensions);
        if (portal.plannedEnvironment) {
            portal.plannedEnvironment = false;
        } else {
            stats.phase(FramePhase.ENVIRONMENT);
            portal.environment.prepare(portal.scene.environment(), portal.scene.contentReach(), camera, portal.skyKind == StreamedShading.SKY_NONE);
            stats.endPhase(FramePhase.ENVIRONMENT);
        }
        if (!tableFrame) {
            stats.phase(FramePhase.UNIFORM_PACK);
            writeViewUniform(portal);
            stats.endPhase(FramePhase.UNIFORM_PACK);
        }
        updateCaps(stream);
        if (portal.sectionsVersion != stream.sectionsVersion) {
            portal.sectionsVersion = stream.sectionsVersion;
            portal.orderDirty = true;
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
            for (Section section : orderedSections(portal, portal.cullFrustum)) {
                section.transform = null;
                portal.drawSections.add(section);
            }
            for (Cap cap : portal.caps.values()) {
                cap.section().transform = null;
                if (!cap.section().layers.isEmpty() && portal.cullFrustum.isVisible(cap.section().bounds)) {
                    portal.drawSections.add(cap.section());
                }
            }
        }
        stats.endPhase(FramePhase.CULL_ORDER);
        markAnimated(portal);
        sortTranslucent(portal);
    }

    /** Keeps the animated textures of the sections this view draws this frame animating (see {@link PortalSpriteActivity}). */
    private static void markAnimated(Portal portal) {
        for (Section section : portal.drawSections) {
            if (section.animated.length != 0) {
                PortalSpriteActivity.drawn(section.animated);
            }
        }
    }

    /** Orders the translucent meshes the projection draws for its camera; projections of one stream share those meshes. */
    private void sortTranslucent(Portal portal) {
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
        portal.environment.renderSky(portal.fullWorld() ? targets.travelSky(portal.key) : targets.sky(dimensions.depth()), portal.target);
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
            DimensionType.Skybox destinationSkybox = PortalEnvironment.skybox(environment.sky());
            mode = shading.shadeMode(sameLevel, cameraSkybox, destinationSkybox, dimensions.depth());
            portal.skyKind = shading.skyKind(cameraSkybox, destinationSkybox);
            portal.foreignShaded = destinationSkybox != cameraSkybox;
        } else {
            portal.shadeTransform.identity();
            portal.shadeDeterminant = 1.0f;
            portal.skyKind = StreamedShading.SKY_NONE;
            portal.foreignShaded = false;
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
        Vector4f plane = portal.fullWorld() ? new Vector4f(0.0f) : cameraPlane(portal);
        PortalViewport viewport = portal.viewport;
        boolean zeroToOne = ClientRenderAccess.zeroToOneDepth();
        ByteBuffer data = viewUniformData.clear();
        data.putFloat(plane.x).putFloat(plane.y).putFloat(plane.z).putFloat(plane.w);
        data.putFloat(viewport.width()).putFloat(viewport.height()).putFloat(viewport.x()).putFloat(viewport.y());
        data.putFloat(zeroToOne ? 1.0f : 0.5f).putFloat(zeroToOne ? 0.0f : 0.5f).putFloat(0.0f).putFloat(0.0f);
        data.putFloat(portal.shadeMode).putFloat(portal.shadeDeterminant).putFloat(portal.skyKind != StreamedShading.SKY_NONE ? 1.0f : 0.0f)
            .putFloat(portal.skyKind);
        if (shadingActive) {
            Vector3d destinationCamera = new Matrix4d(portal.shadeTransform).transformPosition(new Vector3d())
                .add(rootCamera.pos.x, rootCamera.pos.y, rootCamera.pos.z);
            // Water traces rays in destination axes. Undo the mesh rotation in its camera matrix.
            Matrix4f destinationView = new Matrix4f(camera.viewRotationMatrix).mul(PortalProjection.rotation(portal.scene.environment().transform()));
            int frame = data.position();
            shading.writeFrame(data, destinationView, frameProjection, destinationCamera.x, destinationCamera.y, destinationCamera.z,
                portal.target.width, portal.target.height, portal.environment.skyboxKind(), portal.scene.environment());
            shading.writeClouds(data, destinationCamera.x, destinationCamera.y, destinationCamera.z);
            shading.writeLook(data);
            if (portal.shadeMode == StreamedShading.SHADE_LIT_FOREIGN && portal.environment.skyboxKind() == DimensionType.Skybox.OVERWORLD) {
                if (portal.shadow == null) {
                    portal.shadow = new MetalPortalShadow();
                }
                if (portal.shadow.prepare(data, frame, portal.shadeTransform, camera.pos, portal.stream().sectionsVersion)) {
                    drawOverworldShadow(portal);
                }
            }
        } else {
            for (int offset = 0; offset < StreamedShading.FRAME_BYTES + StreamedShading.CLOUD_BYTES + StreamedShading.LOOK_BYTES; offset += Float.BYTES) {
                data.putFloat(0.0f);
            }
        }
        data.flip();
        RenderSystem.getDevice().createCommandEncoder().writeToBuffer(portal.viewUniform.slice(), data);
    }

    private void drawOverworldShadow(Portal portal) {
        MetalPortalShadow shadow = portal.shadow;
        TextureTarget target = shadow.target();
        Matrix4f projection = shadow.casterProjection();
        GpuBufferSlice uniform = targets.shadowProjection().getBuffer(projection);
        Vec3 origin = shadow.origin();
        try (RenderPass pass = PortalPasses.open(() -> "Wormholes Overworld shadow", target.getColorTextureView(),
            Optional.of(new Vector4f()), target.getDepthTextureView(), OptionalDouble.of(0.0))) {
            pass.setPipeline(pipelines.shadow(pass));
            pass.setUniform("ShadowProjection", uniform);
            pass.setUniform("Sampler0", Minecraft.getInstance().getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).textureView(),
                terrainSampler);
            // Casters can be outside the aperture's frustum. Cull against the light instead.
            for (Section section : portal.stream().sections.values()) {
                if (section.failed || section.layers.isEmpty()) {
                    continue;
                }
                float x = (float) ((SectionPos.x(section.key) << 4) - origin.x);
                float y = (float) ((SectionPos.y(section.key) << 4) - origin.y);
                float z = (float) ((SectionPos.z(section.key) << 4) - origin.z);
                if (!projection.testAab(x, y, z, x + 16, y + 16, z + 16)) {
                    continue;
                }
                PortalGpuMesh solid = section.layers.get(ChunkSectionLayer.SOLID);
                PortalGpuMesh cutout = section.layers.get(ChunkSectionLayer.CUTOUT);
                if (solid == null && cutout == null) {
                    continue;
                }
                pass.pushConstants(sectionOffset.clear().putFloat(x).putFloat(y).putFloat(z).putFloat(0).flip());
                if (solid != null) {
                    solid.draw(pass);
                }
                if (cutout != null) {
                    cutout.draw(pass);
                }
            }
        }
    }

    private Matrix4f clippedProjection(Portal portal) {
        // The clipping plane lives in mesh space. Recover depth with the same eye and
        // rotation that drew the terrain, even after the entrance camera has been restored.
        return clippedProjection(portal, portal.contentCamera);
    }

    private Matrix4f clippedProjection(Portal portal, CameraRenderState view) {
        if (portal.fullWorld()) {
            return new Matrix4f(frameProjection);
        }
        return PortalProjection.clip(frameProjection, view.viewRotationMatrix, cameraPlane(portal, view),
            ClientRenderAccess.zeroToOneDepth());
    }

    private Vector4f cameraPlane(Portal portal) {
        return cameraPlane(portal, camera);
    }

    private static Vector4f cameraPlane(Portal portal, CameraRenderState view) {
        if (portal.fullWorld()) {
            return new Vector4f(0.0f);
        }
        AperturePolygon.Plane plane = portal.contentPlane();
        float side = portal.scene.geometry().frontSide() ? 1 : -1;
        return new Vector4f(side * (float) plane.x(), side * (float) plane.y(), side * (float) plane.z(),
            side * (float) plane.signedDistance(new Vec3d(view.pos.x, view.pos.y, view.pos.z)));
    }

    private void drawDestination(Portal portal, RenderDimensions dimensions, PortalFeatureRenderer features,
                                 PipelineCache featurePipelines, PipelineCache previousPipelines, ProjectionType projectionType) {
        stats.phase(FramePhase.UNIFORM_PACK);
        Matrix4f clippedProjection = clippedProjection(portal);
        GpuBufferSlice projection = targets.projection(dimensions.depth()).getBuffer(clippedProjection);
        RenderSystem.setProjectionMatrix(projection, projectionType);
        RenderSystem.setShaderFog(portal.environment.fogBuffer());
        stats.endPhase(FramePhase.UNIFORM_PACK);

        int ceiling = branchCeiling(recursionCeiling, dimensions.depth(), requestedRecursion(portal));
        boolean nested = dimensions.depth() + 1 < ceiling && (!portal.geometry.mirror() || !children.of(portal.key).isEmpty());
        boolean shadedSky = portal.skyKind != StreamedShading.SKY_NONE;
        boolean terrain = drawsLayer(portal, ChunkSectionLayer.TRANSLUCENT);
        boolean translucent = terrain || features.hasTranslucentWork() || !shadedSky && portal.environment.clouds();
        boolean water = terrain && shadingActive && shading.shadesWater();
        // At the end of a branch keep the tile open for particles, glass and weather.
        // Refraction must first sample the opaque scene, including any nested views.
        boolean split = nested || water;
        stats.phase(FramePhase.PASS_ENCODE);
        try (RenderPass pass = destinationPass(portal, shadedSky ? Optional.of(portal.environment.fogData().color) : Optional.empty())) {
            if (drawsLayer(portal, ChunkSectionLayer.SOLID)) {
                drawTerrain(portal, ChunkSectionLayer.SOLID, pass);
            }
            if (drawsLayer(portal, ChunkSectionLayer.CUTOUT)) {
                drawTerrain(portal, ChunkSectionLayer.CUTOUT, pass);
            }
            if (shadedSky && portal.environment.skybox()) {
                drawSky(pass, portal);
            }
            stats.phase(FramePhase.FEATURES);
            features.executeSolid(pass);
            stats.endPhase(FramePhase.FEATURES);
            if (translucent && !split) {
                drawDestinationTranslucent(portal, features, pass, terrain);
            }
        }
        stats.endPhase(FramePhase.PASS_ENCODE);
        if (nested) {
            drawNestedDestinations(portal, dimensions, ceiling, featurePipelines, previousPipelines);
        }
        if (translucent && split) {
            if (nested) {
                stats.phase(FramePhase.UNIFORM_PACK);
                RenderSystem.setProjectionMatrix(projection, projectionType);
                RenderSystem.setShaderFog(portal.environment.fogBuffer());
                stats.endPhase(FramePhase.UNIFORM_PACK);
            }
            stats.phase(FramePhase.PASS_ENCODE);
            if (water) {
                captureScene(portal, clippedProjection);
            }
            try (RenderPass pass = destinationPass(portal, Optional.empty())) {
                drawDestinationTranslucent(portal, features, pass, terrain);
            }
            stats.endPhase(FramePhase.PASS_ENCODE);
        }
    }

    /**
     * The portals seen through this one, each rendered as its own tree and composited into this view. A child prepares
     * its own environment on the way (its lightmap renders into an 8-bit texture) and chooses its own feature pipelines,
     * so the parent's pipeline cache, whose pipelines target the view's colour format, steps aside while the child renders.
     */
    private void drawNestedDestinations(Portal portal, RenderDimensions dimensions, int ceiling, PipelineCache featurePipelines,
                                        PipelineCache previousPipelines) {
        int previousCeiling = recursionCeiling;
        recursionCeiling = ceiling;
        try {
            Matrix4d childSpace = new Matrix4d(portal.contentToRoot)
                .mul(PortalProjection.destinationToSource(portal.scene.environment().transform()));
            boolean sharedDrawn = false;
            for (Portal child : nestedChildren(portal, childSpace)) {
                if (!child.active || child.scene.environment() == null || child.scene.sourceExpired()
                    || child.clipTo(portal, portal.toRoot, childSpace).hidden() || portal.hides(child)) {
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
                    if (!tableFrame) {
                        prepareParentClip(child, portal);
                    }
                    try (RenderPass pass = destinationPass(portal, Optional.empty())) {
                        composite(child, portal, pass, null);
                    }
                    stats.endPhase(FramePhase.PASS_ENCODE);
                    sharedDrawn |= child.stream() == portal.stream();
                }
                camera = portal.contentCamera;
            }
            if (sharedDrawn) {
                sortTranslucent(portal);
            }
        } finally {
            recursionCeiling = previousCeiling;
            camera = portal.contentCamera;
        }
    }

    /**
     * The nodes drawn inside {@code node}: its stream's children, and the node's own aperture again when it stands in
     * the world the node shows, which the server never streams as a child of itself. Inside an alias every child is an
     * alias too, so one stream is drawn once along each path. {@code childSpace} maps the node's destination to the root.
     */
    private List<Portal> nestedChildren(Portal node, Matrix4d childSpace) {
        Portal stream = node.stream();
        List<Portal> branch = children.of(stream.key);
        boolean self = !stream.geometry.mirror() && reentrant(node, childSpace);
        if (node.original == null && !self) return branch;
        List<Portal> nested = new ArrayList<>(branch.size() + (self ? 1 : 0));
        for (Portal child : branch) {
            nested.add(node.original == null ? child : alias(node, child));
        }
        if (self) nested.add(alias(node, stream));
        return nested;
    }

    private boolean reentrant(Portal node, Matrix4d childSpace) {
        PortalScene scene = node.scene;
        EnvironmentState environment = scene.environment();
        if (environment == null) {
            return false;
        }
        boolean plain = !scene.fullWorld() && scene.affine() == null && !scene.geometry().mirror() && environment.scale() == 1.0f;
        String destination = environment.world().dimensionKey();
        String aperture = apertureWorld(node);
        if (!selfNested(plain, destination, aperture, 0.0D, 0.0D)) {
            return false;
        }
        Vector3d eye = new Matrix4d(childSpace).invert().transformPosition(new Vector3d(rootCamera.pos.x, rootCamera.pos.y, rootCamera.pos.z));
        return selfNested(plain, destination, aperture, node.placed.distance(new Vec3d(eye.x, eye.y, eye.z)),
            Minecraft.getInstance().options.getEffectiveRenderDistance() * 16.0D);
    }

    /**
     * Whether a plain aperture shows itself: it stands in the world it opens onto, within the view range of the eye
     * looking through it, as the stencil path re-enters a root view in its own destination.
     */
    static boolean selfNested(boolean plain, String destinationWorld, String apertureWorld, double distance, double range) {
        return plain && destinationWorld != null && destinationWorld.equals(apertureWorld) && distance <= range;
    }

    /** The dimension the node's aperture stands in: the frame's for a root, its parent's destination for a child. */
    private String apertureWorld(Portal node) {
        if (node.parentNode != null) {
            return destinationWorld(node.parentNode);
        }
        int parentKey = node.scene.geometry().parentPortalKey();
        if (parentKey == 0) {
            return frameLevel == null ? null : frameLevel.dimension().identifier().toString();
        }
        Portal parent = portals.get(parentKey);
        return parent == null ? null : destinationWorld(parent);
    }

    private static String destinationWorld(Portal node) {
        EnvironmentState environment = node.scene.environment();
        return environment == null ? null : environment.world().dimensionKey();
    }

    private Portal alias(Portal parentNode, Portal stream) {
        AliasKey key = new AliasKey(parentNode, stream.key);
        Portal alias = aliases.get(key);
        if (alias != null && (alias.original != stream || alias.scene != stream.scene)) {
            release(alias);
            alias = null;
        }
        if (alias == null) {
            alias = new Portal(stream, parentNode);
            aliases.put(key, alias);
        }
        alias.aliasFrame = preparedFrame;
        retry(alias, System.nanoTime());
        alias.active = stream.active && (alias.failure == null || alias.active);
        return alias;
    }

    /** Releases the aliases no frame drew lately or whose stream is gone; a node's aliases are rebuilt when it is drawn again. */
    private void trimAliases(boolean all) {
        for (Iterator<Map.Entry<AliasKey, Portal>> iterator = aliases.entrySet().iterator(); iterator.hasNext();) {
            Portal alias = iterator.next().getValue();
            if (all || portals.get(alias.key) != alias.original || preparedFrame - alias.aliasFrame > ALIAS_IDLE_FRAMES) {
                release(alias);
                iterator.remove();
            }
        }
    }

    private void drawDestinationTranslucent(Portal portal, PortalFeatureRenderer features, RenderPass pass, boolean terrain) {
        if (terrain) {
            drawTerrain(portal, ChunkSectionLayer.TRANSLUCENT, pass);
        }
        stats.phase(FramePhase.FEATURES);
        features.executeTranslucent(pass);
        stats.endPhase(FramePhase.FEATURES);
        if (portal.skyKind == StreamedShading.SKY_NONE) {
            portal.environment.renderClouds(pass);
        }
    }

    /**
     * Hands the shading renderer the view's scene before its translucent terrain: its colour, and its depth re-projected from
     * the clipped projection it was drawn with (the aperture plane as the near plane) to the projection the view's frame
     * carries. The renderer's water reads depth through that projection alone, which the clip plane would skew pixel by pixel.
     */
    private void captureScene(Portal portal, Matrix4fc clippedProjection) {
        Matrix4f clipToDepth = new Matrix4f().translation(0.0f, 0.0f, depthOffset()).scale(1.0f, 1.0f, depthScale());
        Matrix4f clippedToFrame = new Matrix4f(clipToDepth).mul(frameProjection).mul(new Matrix4f(clippedProjection).invert())
            .mul(new Matrix4f(clipToDepth).invert());
        GpuBufferSlice transform = targets.viewDepthTransform().getBuffer(clippedToFrame);
        PortalViewport viewport = portal.viewport;
        try (RenderPass pass = PortalPasses.open(() -> "Wormholes scene copy", portal.target.getColorTextureView(), Optional.empty(),
            targets.sceneDepth(portal.target.getDepthTexture()), OptionalDouble.empty(),
            new RenderPass.RenderArea(viewport.x(), viewport.y(), viewport.width(), viewport.height()))) {
            pass.setPipeline(pipelines.sceneDepth(pass));
            pass.setUniform("SceneDepth", transform);
            pass.setUniform("Sampler0", portal.target.getDepthTextureView(), sampler());
            layerMesh.draw(pass);
            shading.captureScene();
        }
    }

    private static float depthScale() {
        return ClientRenderAccess.zeroToOneDepth() ? 1.0f : 0.5f;
    }

    private static float depthOffset() {
        return ClientRenderAccess.zeroToOneDepth() ? 0.0f : 0.5f;
    }

    private static boolean drawsLayer(Portal portal, ChunkSectionLayer layer) {
        for (Section section : portal.drawSections) {
            if (section.layers.get(layer) != null) {
                return true;
            }
        }
        return false;
    }

    private RenderPass destinationPass(Portal portal, Optional<Vector4fc> clear) {
        PortalViewport viewport = portal.viewport;
        // A scratch target belongs to one view until it is composited. Metal can clear it at tile load
        // instead of preserving the previous view and encoding a separate partial clear.
        // In a mixed frame the render area must limit the clear too. A scissor set after
        // opening the pass cannot protect retained colour and depth from a load-time clear.
        boolean directRoot = directRoots && portal.plannedDemand != null;
        if (shadingActive && clear.isPresent() && !portal.fullWorld() && !(directRoot && preserveDirect)) {
            if (directRoot && !visible.isEmpty()) {
                // The first clear covered the whole texture, including this untouched region.
                clear = Optional.empty();
            }
            RenderPass pass = PortalPasses.open(() -> "Wormholes destination", portal.target.getColorTextureView(),
                clear, portal.target.getDepthTextureView(), clear.isPresent() ? OptionalDouble.of(0.0) : OptionalDouble.empty());
            pass.enableScissor(viewport.x(), viewport.y(), viewport.width(), viewport.height());
            return pass;
        }
        return PortalPasses.open(() -> "Wormholes destination",
            portal.target.getColorTextureView(), clear, portal.target.getDepthTextureView(),
            clear.isPresent() ? OptionalDouble.of(0.0) : OptionalDouble.empty(),
            new RenderPass.RenderArea(viewport.x(), viewport.y(), viewport.width(), viewport.height()));
    }

    private void drawTerrain(Portal portal, ChunkSectionLayer layer, RenderPass pass) {
        boolean reflected = reflected(portal.contentCamera);
        pass.setPipeline(tableFrame ? pipelines.tableTerrain(layer, reflected, rgss, pass) : pipelines.terrain(layer, reflected, rgss, pass));
        RenderSystem.bindDefaultUniforms(pass);
        pass.setUniform("Sampler0", Minecraft.getInstance().getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).textureView(),
            terrainSampler);
        pass.setUniform("Sampler2", portal.environment.lightmap(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
        if (tableFrame) {
            table.bind(pass, portal.tableRow);
        } else {
            pass.setUniform("Portal", portal.viewUniform);
            pass.setUniform("PortalShadow", portal.shadow == null ? portal.environment.lightmap() : portal.shadow.target().getColorTextureView(), sampler());
            pass.setUniform("DynamicTransforms", RenderSystem.getDynamicUniforms().writeTransform(viewTransform(camera, portal.shadeTransform)));
        }
        // Opaque terrain occludes later fragments. Translucent blending still requires far to near.
        int count = portal.drawSections.size();
        for (int i = 0; i < count; i++) {
            Section section = portal.drawSections.get(layer == ChunkSectionLayer.TRANSLUCENT ? i : count - 1 - i);
            PortalGpuMesh mesh = section.layers.get(layer);
            if (mesh == null || section.failed) {
                continue;
            }
            if (tableFrame) {
                if (section.transform == null) {
                    section.transform = RenderSystem.getDynamicUniforms().writeTransform(terrainTransform(camera, section.key, portal.shadeTransform));
                }
                pass.setUniform("DynamicTransforms", section.transform);
            } else {
                pushSectionOffset(pass, section.key);
            }
            if (!drawSection(portal, section, mesh, pass)) {
                continue;
            }
            terrainDraws++;
            frameTerrainDraws++;
            portal.lastDrawFrame = preparedFrame;
        }
    }

    /**
     * Pushes the section's origin relative to the camera; the streamed terrain pipeline adds it to each vertex, so the
     * sections of a pass share one bound uniform set and a draw does not rebuild the pass's descriptors.
     */
    private void pushSectionOffset(RenderPass pass, long sectionKey) {
        pass.pushConstants(writeSectionOffset(sectionOffset, camera, sectionKey));
    }

    /** Writes the section's origin relative to {@code camera} into {@code target} as the terrain draw's push constant. */
    static ByteBuffer writeSectionOffset(ByteBuffer target, CameraRenderState camera, long sectionKey) {
        target.clear();
        target.putFloat((float) ((SectionPos.x(sectionKey) << 4) - camera.pos.x))
            .putFloat((float) ((SectionPos.y(sectionKey) << 4) - camera.pos.y))
            .putFloat((float) ((SectionPos.z(sectionKey) << 4) - camera.pos.z)).putFloat(0.0f).flip();
        return target;
    }

    /** Draws one section; a section whose draw fails is dropped and built again while the rest of the view still draws. */
    private boolean drawSection(Portal portal, Section section, PortalGpuMesh mesh, RenderPass pass) {
        try {
            mesh.draw(pass);
            return true;
        } catch (RuntimeException failure) {
            sectionDrawFailed(portal, section, failure);
            return false;
        }
    }

    private void sectionDrawFailed(Portal portal, Section section, RuntimeException failure) {
        sectionDrawFailures++;
        section.failed = true;
        long now = System.nanoTime();
        if (sectionDrawFailures == 1L || now - lastSectionFailureLog >= SECTION_FAILURE_LOG_NANOS) {
            lastSectionFailureLog = now;
            LOGGER.error("Native portal {} section [{}, {}, {}] failed to draw and is built again ({} section draw failures)",
                portal.key, SectionPos.x(section.key), SectionPos.y(section.key), SectionPos.z(section.key), sectionDrawFailures, failure);
        }
        Portal stream = portal.stream();
        Cap cap = stream.caps.get(section.key);
        if (cap != null && cap.section() == section) {
            stream.caps.remove(section.key);
            closeSection(section);
            stream.sectionsVersion++;
        } else if (stream.sections.get(section.key) == section) {
            release(stream, section.key);
        }
    }

    /** Section draws that failed since the client started; each failed section was dropped and built again. */
    public long sectionDrawFailures() {
        return sectionDrawFailures;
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
        forgetDirect();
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
        return orderedSections(portal, null);
    }

    // Merged draws cull on the GPU and need the entire list. Other draws sort only the sections
    // inside this opening, and can reuse the result while the eye and crop stay stationary.
    private List<Section> orderedSections(Portal portal, Frustum frustum) {
        PortalViewport crop = frustum == null ? null : portal.viewport;
        if (portal.orderDirty || !portal.sortView.matches(camera.pos, crop, frameProjection, camera.viewRotationMatrix)) {
            portal.sortView.set(camera.pos, crop, frameProjection, camera.viewRotationMatrix);
            portal.sortedSections.clear();
            for (Section section : portal.sections.values()) {
                if (!section.layers.isEmpty() && (frustum == null || frustum.isVisible(section.bounds))) {
                    section.sortDistance = distance(section.key);
                    portal.sortedSections.add(section);
                }
            }
            portal.sortedSections.sort(FARTHER_SECTION_FIRST);
            portal.orderDirty = false;
        }
        return portal.sortedSections;
    }

    private static PortalGpuMesh apertureMesh(Portal portal) {
        if (!portal.shaped()) {
            return PortalApertureMesh.quads(portal.renderAperture(), portal.affine == null ? portal.geometry : portal.affine.localGeometry());
        }
        if (portal.affine != null) {
            ApertureDescriptor local = portal.affine.localGeometry();
            int subdivisions = PortalApertureMesh.subdivisions(requestedShapeSubdivisions(), local.apertureWidth(), local.apertureHeight());
            portal.apertureSubdivisions = subdivisions;
            portal.apertureFeather = edgeFeather();
            portal.apertureShape = portal.opening.mesh(portal.affine.localShape(), subdivisions, local.apertureMask());
            return PortalApertureMesh.shaped(portal.apertureShape, portal.affine.localAperture(), local);
        }
        int requested = requestedShapeSubdivisions();
        int subdivisions = PortalApertureMesh.subdivisions(requested, portal.geometry.apertureWidth(), portal.geometry.apertureHeight());
        if (subdivisions < requested) {
            LOGGER.info("Shaped portal {} spans {}x{} cells and uses {} edge subdivisions instead of {} to stay within the mesh budget",
                portal.key, portal.geometry.apertureWidth(), portal.geometry.apertureHeight(), subdivisions, requested);
        }
        portal.apertureSubdivisions = subdivisions;
        portal.apertureFeather = edgeFeather();
        portal.apertureShape = portal.opening.mesh(portal.aperture.planeShape(), subdivisions,
            portal.aperture.hasShape() ? PortalApertureMesh.renderMask(portal.geometry, portal.aperture.planeShape()) : portal.geometry.apertureMask());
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
        if (!portal.shaped()) {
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
        return PortalProjection.apertureView(camera.viewRotationMatrix, camera.pos, portal.affine.meshToSource());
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

    /** The streamed terrain transform of a view's pass; each draw pushes its section's offset. */
    static DynamicGpuData.Transform viewTransform(CameraRenderState camera, Matrix4fc shadeTransform) {
        return new DynamicGpuData.Transform(camera.viewRotationMatrix, WHITE, new Vector3f(), shadeTransform);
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

    private static boolean visiblePortal(Portal portal, Vec3d eye, CameraRenderState camera) {
        return camera.cullFrustum == null || Math.abs(portal.sourcePlane().signedDistance(eye)) < 0.2
            || camera.cullFrustum.isVisible(portal.bounds);
    }

    /** Whether any held section of a column between heights {@code minY} and {@code maxY} can be within reach and in view. */
    private boolean visibleColumn(Portal portal, int x, int z, int minY, int maxY) {
        return withinReach(portal, SectionPos.asLong(x, 0, z)) && portal.cullFrustum.isVisible(new AABB((x << 4) - 1, (minY << 4) - 1,
            (z << 4) - 1, (x << 4) + 17, (maxY << 4) + 17, (z << 4) + 17));
    }

    private boolean visibleSection(Portal portal, long key) {
        int x = SectionPos.x(key) << 4;
        int y = SectionPos.y(key) << 4;
        int z = SectionPos.z(key) << 4;
        return portal.cullFrustum.isVisible(new AABB(x - 1, y - 1, z - 1, x + 17, y + 17, z + 17));
    }

    private void release(Portal portal) {
        if (portal.original != null) {
            portal.drawSections.clear();
            portal.sortedSections.clear();
            portal.sortedTranslucent.clear();
            portal.translucentSections.clear();
            portal.stableSections = List.of();
            portal.stableVersion = -1L;
            releaseTarget(portal);
            if (portal.environment != null) {
                portal.environment.close();
                portal.environment = null;
            }
            closeAperture(portal);
            return;
        }
        for (Section section : portal.sections.values()) {
            if (!retainMesh(portal, section)) {
                closeSection(section);
            }
        }
        portal.sections.clear();
        portal.held.clear();
        closeCaps(portal);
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
            portal.residency++;
        }
    }

    private static void recovered(Portal portal, Failure kind) {
        if (portal.active && portal.failure == kind) {
            portal.failure = null;
        }
    }

    private static void releaseTarget(Portal portal) {
        if (portal.direct != null) {
            portal.direct.forget();
        }
        if (portal.shadow != null) {
            portal.shadow.close();
            portal.shadow = null;
        }
        portal.target = null;
        portal.orderDirty = true;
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
        while (!retainedMeshes.isEmpty() && (retainedProofBytes > 32L * 1024 * 1024 || underPressure())) {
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
        held(portal, cached);
        clearDirty(portal, cached.key);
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

    /** Drops a section's meshes; they close once no draw list of this frame can still hold them. */
    private void closeSection(Section section) {
        section.transform = null;
        for (PortalGpuMesh mesh : section.layers.values()) {
            gpuBytes -= mesh.bytes();
            retiredMeshes.retire(mesh, preparedFrame);
        }
    }

    private void closeRetiredMeshes() {
        retiredMeshes.closeBefore(preparedFrame);
    }

    /**
     * Keeps a cap for every built section the view's clip plane crosses inside its aperture: drops caps whose section or
     * plane is gone, and builds again those whose section mesh or plane changed, showing the old cap until then.
     */
    private void updateCaps(Portal portal) {
        PortalCut cut = portalCut(portal);
        if (!Objects.equals(cut, portal.cut)) {
            portal.cut = cut;
            portal.cutSections = cut == null ? new LongArrayList() : cut.sections(portal.scene.environment().transform());
        }
        boolean changed = false;
        for (Iterator<Long2ObjectMap.Entry<Cap>> iterator = portal.caps.long2ObjectEntrySet().iterator(); iterator.hasNext();) {
            Long2ObjectMap.Entry<Cap> entry = iterator.next();
            Section basis = portal.sections.get(entry.getLongKey());
            if (cut == null || basis == null || basis.layers.isEmpty() || !portal.cutSections.contains(entry.getLongKey())) {
                closeSection(entry.getValue().section());
                iterator.remove();
                changed = true;
            }
        }
        if (changed) {
            portal.sectionsVersion++;
        }
        if (cut == null || models == null) {
            return;
        }
        for (int index = 0; index < portal.cutSections.size(); index++) {
            long key = portal.cutSections.getLong(index);
            Section basis = portal.sections.get(key);
            if (basis == null || basis.layers.isEmpty() || portal.capBuilding.contains(key)) {
                continue;
            }
            Cap cap = portal.caps.get(key);
            if (cap == null || cap.basis() != basis || !cap.cut().equals(cut)) {
                if (cut.capsAny(key, portal.scene.world(key))) {
                    scheduleCap(portal, key, basis, cut);
                } else {
                    Cap previous = portal.caps.put(key, new Cap(new Section(key, basis.revision), basis, cut));
                    if (previous != null) {
                        closeSection(previous.section());
                        portal.sectionsVersion++;
                    }
                }
            }
        }
        int drawable = 0;
        for (Cap cap : portal.caps.values()) {
            drawable += cap.section().layers.isEmpty() ? 0 : 1;
        }
        PortalCutStats.queued(drawable);
    }

    /**
     * The view's clip plane with the kept side positive and the aperture box, in the coordinates its meshes are built in.
     * The terrain shaders discard where the camera plane is positive, so the kept side is the camera plane's negative side.
     */
    private static PortalCut portalCut(Portal portal) {
        if (portal.fullWorld() || portal.scene.geometry().mirror() || portal.bounds == null) {
            return null;
        }
        AperturePolygon.Plane plane = portal.contentPlane();
        double side = portal.scene.geometry().frontSide() ? -1.0D : 1.0D;
        Matrix4d sourceToContent = contentSpace(portal, new Matrix4d()).invert();
        AABB bounds = portal.bounds;
        double minX = Double.POSITIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        double maxZ = Double.NEGATIVE_INFINITY;
        Vector3d corner = new Vector3d();
        for (int index = 0; index < 8; index++) {
            sourceToContent.transformPosition((index & 1) == 0 ? bounds.minX : bounds.maxX, (index & 2) == 0 ? bounds.minY : bounds.maxY,
                (index & 4) == 0 ? bounds.minZ : bounds.maxZ, corner);
            minX = Math.min(minX, corner.x);
            minY = Math.min(minY, corner.y);
            minZ = Math.min(minZ, corner.z);
            maxX = Math.max(maxX, corner.x);
            maxY = Math.max(maxY, corner.y);
            maxZ = Math.max(maxZ, corner.z);
        }
        return new PortalCut(side * plane.x(), side * plane.y(), side * plane.z(), side * plane.offset(), minX, minY, minZ, maxX, maxY, maxZ);
    }

    private void scheduleCap(Portal portal, long key, Section basis, PortalCut cut) {
        Minecraft minecraft = Minecraft.getInstance();
        BlockAndTintGetter world = portal.scene.world(key);
        BlockStateModelSet blockModels = models;
        FluidStateModelSet fluidModels = minecraft.getModelManager().getFluidStateModelSet();
        BlockColors colors = minecraft.getBlockColors();
        boolean smoothLighting = ambientOcclusion;
        boolean cutout = cutoutLeaves;
        PortalTerrainMaterials materials = portal.materials;
        int generation = portal.generation;
        portal.capBuilding.add(key);
        PortalCutStats.built();
        CompletableFuture.supplyAsync(() -> PortalSectionMesh.compileCaps(key, world, blockModels, fluidModels, colors, smoothLighting, cutout,
                materials, cut), compiler)
            .whenComplete((mesh, failure) -> capCompletions.add(new CapCompletion(portal, key, basis, cut, generation, mesh, failure)));
    }

    private void finishCap(CapCompletion completion) {
        Portal portal = completion.portal();
        PortalSectionMesh mesh = completion.mesh();
        portal.capBuilding.remove(completion.key());
        if (!portal.active || portal.generation != completion.generation() || !completion.cut().equals(portal.cut)
            || portal.sections.get(completion.key()) != completion.basis()) {
            if (mesh != null) {
                mesh.close();
            }
            return;
        }
        if (completion.failure() != null) {
            Throwable cause = completion.failure().getCause() == null ? completion.failure() : completion.failure().getCause();
            if (cause instanceof Error error) {
                throw error;
            }
            capBuildFailed(portal, completion, cause);
            return;
        }
        try (mesh) {
            Section section = new Section(completion.key(), completion.basis().revision);
            for (Map.Entry<ChunkSectionLayer, MeshData> entry : mesh.meshes().entrySet()) {
                PortalGpuMesh uploaded = new PortalGpuMesh(entry.getValue(), entry.getKey() == ChunkSectionLayer.TRANSLUCENT ? mesh.translucentSort() : null);
                section.layers.put(entry.getKey(), uploaded);
                gpuBytes += uploaded.bytes();
            }
            Cap previous = portal.caps.put(completion.key(), new Cap(section, completion.basis(), completion.cut()));
            if (previous != null) {
                closeSection(previous.section());
            }
            portal.sectionsVersion++;
        } catch (RuntimeException uploadFailure) {
            capBuildFailed(portal, completion, uploadFailure);
        }
    }

    /** Keeps an empty cap for the failed basis and cut, so the cap is built again only once its section or plane changes. */
    private void capBuildFailed(Portal portal, CapCompletion completion, Throwable failure) {
        sectionBuildFailures++;
        long now = System.nanoTime();
        if (sectionBuildFailures == 1L || now - lastSectionFailureLog >= SECTION_FAILURE_LOG_NANOS) {
            lastSectionFailureLog = now;
            LOGGER.error("Native portal {} cap of section [{}, {}, {}] failed to build ({} section build failures)", portal.key,
                SectionPos.x(completion.key()), SectionPos.y(completion.key()), SectionPos.z(completion.key()), sectionBuildFailures, failure);
        }
        Cap previous = portal.caps.put(completion.key(), new Cap(new Section(completion.key(), completion.basis().revision), completion.basis(), completion.cut()));
        if (previous != null) {
            closeSection(previous.section());
        }
        portal.sectionsVersion++;
    }

    private void closeCaps(Portal portal) {
        for (Cap cap : portal.caps.values()) {
            closeSection(cap.section());
        }
        portal.caps.clear();
        portal.cut = null;
        portal.cutSections = new LongArrayList();
    }

    private record MeshCompletion(Portal portal, long key, long revision, int generation, PortalScene.MeshIdentity identity, PortalSectionMesh mesh, Throwable failure) {
    }

    /** A section's cut cap, built from the section mesh it sits in and the plane it caps. */
    private record Cap(Section section, Section basis, PortalCut cut) {
    }

    private record CapCompletion(Portal portal, long key, Section basis, PortalCut cut, int generation, PortalSectionMesh mesh, Throwable failure) {
    }

    private record RenderDimensions(int width, int height, int depth) {
    }

    /** An alias of a stream drawn inside one node; the node is compared by identity. */
    private record AliasKey(Portal parent, int stream) {
    }

    private enum Failure {
        CONTENT,
        FRAME,
        FEATURES
    }

    private static final class Portal {
        private final int key;
        private PortalScene scene;
        private ApertureDescriptor geometry;
        /** The aperture's placed surface, built once per {@link #geometry}. */
        private PortalSurface placed;
        private final Matrix4d toRoot = new Matrix4d();
        private final Matrix4d contentToRoot = new Matrix4d();
        private final List<Section> drawSections = new ArrayList<>();
        private final List<Section> sortedSections = new ArrayList<>();
        private final PortalSortView sortView = new PortalSortView();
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
        private PortalParentClip clip;
        private PortalParentClip uploadedClip;
        private PortalViewport viewport;
        private ApertureCoverage coverage;
        private int uniformWidth;
        private int uniformHeight;
        private AperturePolygon aperture;
        private AffinePortalSurface affine;
        private AABB bounds;
        private Vec3 blockedEye;
        private final Long2ObjectOpenHashMap<Section> sections;
        private final LongLinkedOpenHashSet dirty = new LongLinkedOpenHashSet();
        /** Dirty sections that had a mesh when marked, changed ones first; a section evicted since moves to {@link #firstBuilds} when met. */
        private final LongLinkedOpenHashSet rebuilds = new LongLinkedOpenHashSet();
        /** Dirty sections that had no mesh when marked, walked nearest first; a section built since moves to {@link #rebuilds} when met. */
        private final SectionColumns firstBuilds = new SectionColumns();
        /** Dirty sections that were empty or had a reusable mesh when marked: installed without a compile slot. */
        private final LongLinkedOpenHashSet cheap = new LongLinkedOpenHashSet();
        /** Resident sections holding mesh bytes, walked farthest first when the budget evicts. */
        private final SectionColumns held = new SectionColumns();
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
        private final SectionColumns evicted = new SectionColumns();
        /** Where the view's clip plane slices blocks, by section, drawn after the sections; null while the view has no plane. */
        private PortalCut cut;
        private LongArrayList cutSections = new LongArrayList();
        private final Long2ObjectOpenHashMap<Cap> caps;
        private final LongOpenHashSet capBuilding = new LongOpenHashSet();
        private long cameraSection = Long.MIN_VALUE;
        /** Advances when the view is rebuilt from nothing, so the next maintain scans the scene again. */
        private long residency;
        private PortalScene scannedScene;
        private long scannedContent = -1L;
        private long scannedResidency = -1L;
        private long restoreSequence;
        private boolean active = true;
        private Failure failure;
        private long contentFailureSection;
        private long retryAt;
        private int generation;
        private PortalTerrainMaterials materials = PortalTerrainMaterials.VANILLA;
        private MetalPortalShadow shadow;
        private int shadeMode = StreamedShading.SHADE_VANILLA;
        private int skyKind = StreamedShading.SKY_NONE;
        private boolean foreignShaded;
        private float shadeDeterminant = 1.0f;
        private final Matrix4f shadeTransform = new Matrix4f();
        private TextureTarget target;
        private GpuBufferSlice directTransform;
        private DirectPortalCapture direct;
        private PortalEnvironmentRenderer environment;
        private PortalGpuMesh apertureMesh;
        private boolean apertureReady;
        private PortalOpening.Frame opening = PortalOpening.Frame.OPEN;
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
        /** The portal whose stream an alias draws; null for a portal that owns its stream. */
        private final Portal original;
        /** The node an alias is drawn inside. */
        private final Portal parentNode;
        private long aliasFrame;

        private boolean fullWorld() {
            return affine == null && scene.fullWorld();
        }

        private boolean shaped() {
            return opening.active() || (affine == null ? aperture.hasShape() : !affine.sample().shape().isFull());
        }

        private void advanceOpening() {
            PortalOpening.Frame frame = java.util.Objects.requireNonNullElse(scene.openingFrame(), PortalOpening.Frame.OPEN);
            if (!opening.equals(frame)) {
                closeAperture(this);
                opening = frame;
            }
        }

        private Portal(int key, PortalScene scene) {
            this.key = key;
            this.scene = scene;
            this.original = null;
            this.parentNode = null;
            this.sections = new Long2ObjectOpenHashMap<>();
            this.caps = new Long2ObjectOpenHashMap<>();
            updateGeometry();
        }

        /**
         * Another projection of {@code original}'s stream, drawn inside {@code parentNode}: it reads the original's
         * sections and caps and never builds, evicts or closes them, and owns only what one projection needs.
         */
        private Portal(Portal original, Portal parentNode) {
            this.key = original.key;
            this.scene = original.scene;
            this.original = original;
            this.opening = original.opening;
            this.parentNode = parentNode;
            this.sections = original.sections;
            this.caps = original.caps;
            updateGeometry();
        }

        private Portal stream() {
            return original == null ? this : original;
        }

        private boolean visibleIn(PortalViewSelection.Camera camera) {
            return affine == null ? PortalViewSelection.visible(placed, camera)
                : PortalViewSelection.beyondExit(affine.localAperture(), affine.meshToSource(), camera);
        }

        private boolean hides(Portal child) {
            var terrain = scene.terrain();
            if (terrain == null || sections.isEmpty() || fullWorld()) return false;
            return ProjectionOcclusion.inside(contentCamera.pos, contentPlane(), geometry.frontSide(), scene.environment().transform(),
                child.bounds, new StreamedOcclusion(terrain, key -> {
                    Section section = sections.get(key);
                    return section != null && !section.failed && section.layers.containsKey(ChunkSectionLayer.SOLID)
                        && drawSections.contains(section) ? section.revision : -1L;
                }));
        }

        private PortalParentClip clipTo(Portal parent, Matrix4d parentSpace, Matrix4d childSpace) {
            updateAffine();
            clip = PortalParentClip.resolve(clip, parent.sourcePlane(), parent.geometry.frontSide(), parentSpace, childSpace,
                geometry, renderAperture(), affine);
            return clip;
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
            if (sample == null && affine == null || affine != null && affine.current(sample, geometry)) {
                return;
            }
            if (parentClip != null) {
                parentClip.close();
                parentClip = null;
            }
            blockedEye = null;
            AffinePortalSurface previous = affine;
            affine = sample == null ? null : new AffinePortalSurface(sample, previous, geometry);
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
            blockedEye = null;
            geometry = scene.geometry();
            placed = PortalSurface.of(geometry);
            aperture = placed.aperture();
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
        /** Its draw failed; skipped until it is built again. */
        private boolean failed;
        /** The animated sprites its mesh samples. */
        private TextureAtlasSprite[] animated = new TextureAtlasSprite[0];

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
