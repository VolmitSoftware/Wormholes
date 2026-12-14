package art.arcane.wormholes.modded.client.render;

import art.arcane.wormholes.modded.client.ClientMeshWorld;
import art.arcane.wormholes.modded.client.ClientPortal;
import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.client.WormholesClientConfig;
import art.arcane.wormholes.modded.client.render.iris.IrisMeshFrame;
import art.arcane.wormholes.modded.client.render.iris.IrisMeshCamera;
import art.arcane.wormholes.modded.client.render.iris.IrisViewPipelines;
import art.arcane.wormholes.modded.client.render.iris.IrisMeshMaterials;
import art.arcane.wormholes.modded.client.render.stencil.PortalStencilRenderer;
import art.arcane.wormholes.modded.client.render.stencil.PortalViews;
import art.arcane.wormholes.modded.client.render.stencil.PortalStencil;
import art.arcane.wormholes.modded.client.render.stencil.PortalSurface;
import art.arcane.wormholes.modded.client.render.stencil.PortalViewSelection;

import art.arcane.optics.aperture.AperturePolygon;
import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.wormholes.modded.client.PortalOpening;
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
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.logging.LogUtils;
import com.mojang.blaze3d.GpuOutOfMemoryException;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.textures.GpuSampler;
import com.mojang.blaze3d.textures.AddressMode;
import com.mojang.blaze3d.textures.FilterMode;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.doubles.DoubleArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.TextureFilteringMethod;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.renderer.DynamicUniforms;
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

import java.lang.invoke.MethodHandles;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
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
    static final long RETRY_NANOS = 5_000_000_000L;
    private static final long SECTION_FAILURE_LOG_NANOS = 1_000_000_000L;
    private static final long BUILD_DISPATCH_NANOS = 2_000_000L;
    /** An eye this close to a styled aperture sees it live, so walking through it never meets a held picture. */
    public static final double STYLE_LIVE_DISTANCE = 2.0D;
    private static final Vector4fc WHITE = new Vector4f(1.0f);
    private static final Matrix4fc IDENTITY_TEXTURE = new Matrix4f();
    private static final Comparator<Section> FARTHER_SECTION_FIRST = Comparator.comparingDouble((Section section) -> section.sortDistance).reversed();
    static final int MESH_WORKERS = Math.max(1, Math.min(Runtime.getRuntime().availableProcessors() - 2, 6));
    /** Completions are drained once a frame, so each worker keeps a second job queued behind the one it is meshing. */
    static final int BUILD_SLOTS = MESH_WORKERS * 2;
    private static final ClientPortalRenderer INSTANCE = new ClientPortalRenderer();
    private final Int2ObjectOpenHashMap<Portal> portals = new Int2ObjectOpenHashMap<>();
    private final ExecutorService compiler = Executors.newFixedThreadPool(MESH_WORKERS, Thread.ofPlatform().daemon()
        .priority(Thread.NORM_PRIORITY - 1).name("Wormholes portal mesher ", 1).factory());
    private final LongArrayList selectionMoved = new LongArrayList();
    private final FrameRetirement<AutoCloseable> retiredMeshes = new FrameRetirement<>();
    private long sectionDrawFailures;
    private long sectionBuildFailures;
    private long lastSectionFailureLog;
    private final ConcurrentLinkedQueue<MeshCompletion> meshCompletions = new ConcurrentLinkedQueue<>();
    private final ConcurrentLinkedQueue<CapCompletion> capCompletions = new ConcurrentLinkedQueue<>();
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
    private TextureTarget portalLayer;
    private PortalGpuMesh layerMesh;
    private final Matrix4f frameProjection = new Matrix4f();
    private int pendingBuilds;
    private int residentBuilds;
    private int lastBuildPortal;
    private long buildBudgetNanos = BUILD_DISPATCH_NANOS;
    private long retainedSequence;
    private long gpuBytes;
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
    private boolean rgss;
    private int anisotropy;
    private boolean ambientOcclusion;
    private boolean cutoutLeaves;
    private PortalTerrainMaterials shadedMaterials;
    private boolean drawingShaded;
    private int recursionCeiling = PortalRenderTargets.DEPTHS;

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

    public static ClientPortalRenderer instance() {
        return INSTANCE;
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
        for (Section section : portal.sections.values()) {
            if (section.clip != null) {
                section.clip.close();
                section.clip = null;
            }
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

    /** Recounts styled portals when scenes or styles change, and frees the surface of every portal whose style was cleared. */
    private void followStyles() {
        boolean styled = false;
        for (Portal portal : portals.values()) {
            if (!portal.scene.style().isNone()) {
                styled = true;
            } else {
                portal.styled = false;
                closeSurface(portal);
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

    /** Marks the portals drawn from a style surface this frame. Affine apertures, full-world views and shader pack frames show their live view. */
    private void markStyled() {
        styleNanos = System.nanoTime();
        Vec3d eye = new Vec3d(rootCamera.pos.x, rootCamera.pos.y, rootCamera.pos.z);
        for (Portal portal : portals.values()) {
            portal.styled = false;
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
        }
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
        return new StyleProof(false, portal.surfaceFrame == preparedFrame, surface == null ? 0L : surface.captures(),
            surface == null ? 0.0f : surface.weight(), surface == null ? 0L : surface.capturedNanos(), surface == null ? 0L : surface.previousNanos());
    }

    public record StyleProof(boolean planned, boolean surfaceDrawn, long captures, float weight, long capturedNanos, long previousNanos) {}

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
        PortalPipelines replacement = null;
        try {
            resourceReload();
            replacement = new PortalPipelines();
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
        if (!streamedContext()) {
            if (!PortalStencilRenderer.instance().nested()) {
                discardFrame();
                retiredMeshes.closeAll();
            }
            return;
        }
        preparedFrame++;
        if (!PortalStencilRenderer.instance().nested()) {
            closeRetiredMeshes();
        }
        frameTerrainDraws = 0L;
        frameLevel = activeLevel();
        shaded.clear();
        shadedMaterials = null;
        finishBuilds();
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
            buildDemand.clear();
            RenderSystem.setShaderFog(fog);
            this.camera = rootCamera;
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
        boolean currentCutoutLeaves = minecraft.options.cutoutLeaves().get();
        if (models != currentModels || currentAmbientOcclusion != ambientOcclusion || currentCutoutLeaves != cutoutLeaves) {
            invalidateMeshes();
            models = currentModels;
            ambientOcclusion = currentAmbientOcclusion;
            cutoutLeaves = currentCutoutLeaves;
        }
        reachSections = minecraft.options.getEffectiveRenderDistance();
        rgss =minecraft.options.textureFiltering().get() == TextureFilteringMethod.RGSS;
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
        RenderTarget main = ClientRenderAccess.mainTarget(minecraft);
        frameWidth = main.width;
        frameHeight = main.height;
        RenderDimensions dimensions = new RenderDimensions(main.width, main.height, 0);
        portalLayer = null;
        if (layerMesh == null) {
            layerMesh = fullscreenMesh();
        }
        for (Portal portal : portals.values()) {
            portal.advanceOpening();
            portal.rendered = false;
            portal.rendering = false;
            portal.target = null;
        }
        if (styleRevision != ClientPortal.styleRevision()) {
            styleRevision = ClientPortal.styleRevision();
            followStyles();
        }
        if (anyStyled) {
            markStyled();
        }
        for (Portal portal : portals.values()) {
            if (sourceCurrent(portal.scene, minecraft.level) && PortalScene.streamedRoot(portal.scene)
                && renderTree(portal, new Matrix4d(), null, dimensions)
                && shadedMaterials == null) {
                boolean first = portalLayer == null;
                if (first) {
                    portalLayer = targets.layer(main.width, main.height);
                }
                visible.add(portal);
                prepareComposite(portal);
                try (RenderPass pass = first
                    ? PortalPasses.cleared("Wormholes aperture layer", portalLayer.getColorTextureView(), portalLayer.getDepthTextureView())
                    : PortalPasses.open("Wormholes aperture layer", portalLayer.getColorTextureView(), portalLayer.getDepthTextureView())) {
                    composite(portal, null, pass);
                }
            }
        }
        if (shadedMaterials != null) {
            for (IrisMeshCamera selected : selectedShadedCameras(PortalStencilRenderer.instance().streamedPreparationBudget())) {
                IrisViewPipelines.prepareMesh(selected);
            }
        }
        dispatchBuilds();
        for (Portal portal : portals.values()) {
            if (!portal.rendered) {
                releaseTarget(portal);
            }
        }
        targets.endFrame();
        this.camera = rootCamera;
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
                CLIP_DEPTH);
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
            boolean rendered = renderTree(portal, new Matrix4d(), null, dimensions);
            if (rendered && shadedMaterials == null) {
                PortalStencil.restore(dimensions.depth());
                RenderSystem.setProjectionMatrix(outerProjection, outerType);
                prepareComposite(portal);
                try (RenderPass pass = PortalPasses.open("Wormholes nested apertures", main.getColorTextureView(), main.getDepthTextureView())) {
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
                if (renderTree(child, childSpace, childViewport(portal, dimensions), childDimensions(dimensions))) {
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

    public void composite() {
        if (PortalShaderScope.shadowPass() || PortalShaderScope.shaders() || !frameCurrent() || visible.isEmpty() || portalLayer == null) {
            return;
        }
        RenderTarget main = ClientRenderAccess.mainTarget(Minecraft.getInstance());
        try (RenderPass pass = PortalPasses.open("Wormholes apertures", main.getColorTextureView(), main.getDepthTextureView())) {
            compositeLayer(pass);
        }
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
             RenderPass pass = PortalPasses.open("Wormholes shader apertures", main.getColorTextureView(), main.getDepthTextureView())) {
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

    private void drawLayer(RenderPass pass, RenderTarget layer) {
        // The layer is full size. Only the bounds of the root apertures can contribute colour or depth.
        int left = layer.width, bottom = layer.height, right = 0, top = 0;
        for (Portal portal : visible) {
            PortalViewport view = portal.viewport;
            left = Math.min(left, view.x());
            bottom = Math.min(bottom, view.y());
            right = Math.max(right, view.x() + view.width());
            top = Math.max(top, view.y() + view.height());
        }
        pass.enableScissor(left, bottom, right - left, top - bottom);
        pass.setPipeline(pipelines.layer());
        RenderSystem.bindDefaultUniforms(pass);
        pass.bindTexture("Sampler0", layer.getColorTextureView(), sampler());
        pass.bindTexture("Sampler1", layer.getDepthTextureView(), sampler());
        layerMesh.draw(pass);
    }

    private void failFrame(RuntimeException failure) {
        for (Portal portal : portals.values()) {
            fail(portal, Failure.FRAME, failure);
        }
        visible.clear();
    }

    private boolean renderTree(Portal portal, Matrix4d toRoot, PortalViewport parentViewport, RenderDimensions dimensions) {
        try {
            return renderTreeContent(portal, toRoot, parentViewport, dimensions);
        } catch (RuntimeException failure) {
            fail(portal, Failure.FRAME, failure);
            return false;
        } finally {
            portal.rendering = false;
        }
    }

    private boolean renderTreeContent(Portal portal, Matrix4d toRoot, PortalViewport parentViewport, RenderDimensions dimensions) {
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
        StreamDemand demand = selectPortal(portal, rootCamera, toRoot, frameProjection, parentViewport, dimensions,
            CLIP_DEPTH);
        if (demand == null) {
            return false;
        }
        portal.toRoot.set(toRoot);
        portal.contentToRoot.set(demand.contentToRoot());
        portal.camera = demand.camera();
        portal.contentCamera = demand.contentCamera();
        portal.viewport = demand.viewport();
        camera = portal.contentCamera;
        boolean styled = portal.styled;
        if (styled && !surfaceDue(portal, dimensions)) {
            // meshes stay resident between captures, so the next one (or a held view's release) shows the current destination
            portal.cullFrustum = portal.viewport.frustum(camera, frameProjection, dimensions.width(), dimensions.height());
            maintain(portal);
            camera = portal.camera;
            portal.surfaceFrame = preparedFrame;
            portal.rendered = true;
            recovered(portal, Failure.FRAME);
            return true;
        }
        portal.cullFrustum = portal.viewport.frustum(camera, frameProjection, dimensions.width(), dimensions.height());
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
        portal.surface.follow(portal.scene.style(), portal.geometry, frameWidth, frameHeight);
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
        portal.surface.capture(pipelines, portal.target, apertureToClip, portal.viewport, layerMesh, preparedFrame, styleNanos);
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
        result.fogData = rootCamera.fogData;
        result.fogType = rootCamera.fogType;
        result.entityRenderState = rootCamera.entityRenderState;
        result.depthFar = rootCamera.depthFar;
        result.initialized = true;
        result.hudFov = rootCamera.hudFov;
        return result;
    }

    private void prepareComposite(Portal portal) {
        if (portal.target == null && !surfaceDrawn(portal) || portal.apertureMesh == null) {
            return;
        }
        camera = portal.camera;
        portal.compositeTransform = portal.affine == null
            ? transform(portal.scene.geometry().originX(), portal.scene.geometry().originY(), portal.scene.geometry().originZ())
            : PortalPasses.transform(affineApertureView(portal));
    }

    private void composite(Portal portal, Portal parent, RenderPass pass) {
        boolean surface = surfaceDrawn(portal);
        if (portal.target == null && !surface || portal.apertureMesh == null) {
            return;
        }
        camera = portal.camera;
        boolean shaped = portal.shaped();
        pass.setPipeline(surface ? pipelines.surface(shaped) : shaped ? pipelines.compositeShape() : pipelines.composite());
        RenderSystem.bindDefaultUniforms(pass);
        GpuBufferSlice transform = portal.compositeTransform;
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
                AperturePolygon.Plane plane = parent.sourcePlane();
                float side = parent.scene.geometry().frontSide() ? 1 : -1;
                Matrix4d childToParent = new Matrix4d(parent.toRoot).invert().mul(portal.toRoot);
                if (portal.affine != null) {
                    childToParent.mul(portal.affine.meshToSource());
                }
                Vector4d transformed = childToParent.transpose().transform(new Vector4d(plane.x(), plane.y(), plane.z(), plane.offset()));
                double offset = portal.affine == null ? transformed.w + transformed.x * portal.scene.geometry().originX()
                    + transformed.y * portal.scene.geometry().originY() + transformed.z * portal.scene.geometry().originZ() : transformed.w;
                portal.parentClip = uniform(new Vector4f(side * (float) transformed.x, side * (float) transformed.y,
                    side * (float) transformed.z, side * (float) offset), new PortalViewport(0, 0, parent.target.width, parent.target.height));
            }
            clip = portal.parentClip;
        }
        pass.setUniform("Portal", clip);
        if (surface) {
            portal.surface.bind(pass);
        } else {
            pass.bindTexture("Sampler0", portal.target.getColorTextureView(), sampler());
        }
        portal.apertureMesh.draw(pass);
        if (portal.lastDrawFrame == preparedFrame) {
            portal.lastCompositeFrame = preparedFrame;
        }
        ApertureCoating coating = portal.scene.coating();
        boolean mirror = portal.scene.geometry().mirror();
        if (!coating.isNone(mirror)) {
            pass.setPipeline(pipelines.coating(shaped));
            RenderSystem.bindDefaultUniforms(pass);
            pass.setUniform("DynamicTransforms", transform);
            pass.setUniform("Portal", clip);
            pass.setUniform("Coating", CoatingUniforms.buffer(coating, mirror));
            portal.apertureMesh.draw(pass);
        }
        if (shaped && portal.apertureFeather > 0.0F) {
            pass.setPipeline(pipelines.feather());
            RenderSystem.bindDefaultUniforms(pass);
            pass.setUniform("DynamicTransforms", transform);
            pass.setUniform("Portal", clip);
            pass.setUniform("Feather", featherUniform(portal));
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
        }
    }

    /** Section meshes or caps that failed to build since the client started; each was contained to its section. */
    public long sectionBuildFailures() {
        return sectionBuildFailures;
    }

    /**
     * Trims the view meshes as {@link MeshBudget#trim} decides: under a refusal the device enforced, and on the frame of
     * one, retained meshes and then resident meshes farthest from their view's camera go until use is back to seven
     * eighths of it. A refusal holds until {@link MeshBudget#ceiling} releases it. Sections without mesh bytes free
     * nothing and are never evicted.
     */
    private void trim() {
        refusedAtBytes = MeshBudget.ceiling(gpuBytes, refusedAtBytes, trimmedBytes);
        MeshBudget.Trim trim = MeshBudget.trim(gpuBytes, refusedAtBytes, refusedThisFrame, 0L, 0L);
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
        if (overflow <= 0L) {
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
        }
    }

    private boolean underPressure() {
        return MeshBudget.trim(gpuBytes, refusedAtBytes, false, 0L, 0L) != null;
    }

    /** Drops a resident section's mesh; the section stays dirty so it is built again once wanted. */
    private void release(Portal portal, long key) {
        Section section = portal.sections.remove(key);
        portal.held.remove(key);
        portal.orderDirty = true;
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

    private double distance(long key, Portal portal) {
        Vec3 eye = (portal.contentCamera == null ? rootCamera : portal.contentCamera).pos;
        double x = (SectionPos.x(key) << 4) + 8.0 - eye.x;
        double y = (SectionPos.y(key) << 4) + 8.0 - eye.y;
        double z = (SectionPos.z(key) << 4) + 8.0 - eye.z;
        return x * x + y * y + z * z;
    }

    private boolean renderPortal(Portal portal, RenderDimensions dimensions) {
        prepareDestination(portal, dimensions);
        maintain(portal);
        if (shadedMaterials != null) {
            if (!drawingShaded && streamedGeometry(portal)) {
                shaded.add(portal);
            }
            return true;
        }
        GpuBufferSlice previousProjection = RenderSystem.getProjectionMatrixBuffer();
        GpuBufferSlice previousFog = RenderSystem.getShaderFog();
        ProjectionType projectionType = RenderSystem.getProjectionType();
        PortalFeatureRenderer features = targets.features(dimensions.depth());
        try (PortalLightmapScope lightmap = new PortalLightmapScope(portal.environment.lightmap())) {
            features.prepare(portal.scene, camera, portal.cullFrustum);
            clearDestinationSky(portal, dimensions, projectionType);
            Matrix4f clippedProjection = clippedProjection(portal);
            RenderSystem.setProjectionMatrix(targets.projection(dimensions.depth()).getBuffer(clippedProjection), projectionType);
            RenderSystem.setShaderFog(portal.environment.fogBuffer());
            drawDestinationSolid(portal, features);
            drawNestedDestinations(portal, dimensions);
            RenderSystem.setProjectionMatrix(targets.projection(dimensions.depth()).getBuffer(clippedProjection), projectionType);
            RenderSystem.setShaderFog(portal.environment.fogBuffer());
            drawDestinationTranslucent(portal, features);
        } finally {
            clearTerrainTransforms(portal);
            try {
                features.closeFrame();
                portal.environment.endFrame();
            } finally {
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
                && !portal.visibleIn(selection.camera())) {
                continue;
            }
            RenderDimensions dimensions = new RenderDimensions(selection.width(), selection.height(), depth);
            StreamDemand demand = selectPortal(portal, root, toRoot, projection, parentViewport, dimensions, clipDepth);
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

    private static StreamDemand selectPortal(Portal portal, CameraRenderState root, Matrix4d toRoot, Matrix4f projection,
                                            PortalViewport parentViewport, RenderDimensions dimensions, BooleanSupplier clipDepth) {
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
        PortalViewport viewport = PortalViewport.coverage(portal.renderAperture(), portal.affine == null ? viewProjection
            : new Matrix4d(viewProjection).mul(portal.affine.meshToSource()), dimensions.width(), dimensions.height(), clipDepth.getAsBoolean(), 16);
        if (viewport != null && parentViewport != null) {
            viewport = viewport.intersect(parentViewport);
        }
        return viewport == null ? null : new StreamDemand(camera, contentCamera, contentToRoot, viewport);
    }

    public record StreamSelection(PortalViewSelection.Camera camera, int width, int height) {
    }

    private record StreamDemand(CameraRenderState camera, CameraRenderState contentCamera, Matrix4d contentToRoot, PortalViewport viewport) {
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
        PortalFeatureRenderer features = targets.features(dimensions.depth());
        IrisMeshFrame.View view = new IrisMeshFrame.View(meshCamera(portal), shaderCamera.getViewRotationMatrix(new Matrix4f()), frameProjection,
            portal.environment.fogData().color, PortalProjection.clipDistance(frameProjection, camera.viewRotationMatrix, cameraPlane(portal)),
            Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false));
        try (PortalTextureScope textures = PortalTextureScope.capture();
             PortalFramebufferScope framebuffer = PortalFramebufferScope.capture();
             PortalLightmapScope lightmap = new PortalLightmapScope(portal.environment.lightmap());
             IrisMeshFrame frame = IrisMeshFrame.open(view)) {
            RenderSystem.setProjectionMatrix(targets.projection(dimensions.depth()).getBuffer(frameProjection), projectionType);
            RenderSystem.setShaderFog(portal.environment.fogBuffer());
            frame.sky(() -> portal.environment.renderSky(portal.fullWorld() ? targets.travelSky(portal.key) : targets.sky(dimensions.depth())));
            frame.content(camera.viewRotationMatrix);
            features.prepare(portal.scene, camera, portal.cullFrustum);
            drawOpaqueTerrain(portal, frame);
            features.executeSolid();
            frame.translucents();
            drawTranslucentTerrain(portal, frame);
            features.executeTranslucent();
            portal.environment.renderClouds();
        } finally {
            clearTerrainTransforms(portal);
            try {
                features.closeFrame();
                portal.environment.endFrame();
            } finally {
                RenderSystem.setProjectionMatrix(previousProjection, projectionType);
                RenderSystem.setShaderFog(previousFog);
                camera = portal.camera;
            }
        }
    }

    private static RenderPass shadedPass() {
        RenderTarget main = ClientRenderAccess.mainTarget(Minecraft.getInstance());
        return PortalPasses.open("Wormholes shaded destination", main.getColorTextureView(), main.getDepthTextureView());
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
        portal.held.clear();
        closeCaps(portal);
        portal.sortedSections.clear();
        portal.drawSections.clear();
        portal.orderDirty = true;
        portal.evicted.clear();
        for (LongIterator sections = portal.scene.sectionKeys().iterator(); sections.hasNext();) {
            markDirty(portal, sections.nextLong(), false);
        }
    }

    private void prepareDestination(Portal portal, RenderDimensions dimensions) {
        if (portal.uniformWidth != dimensions.width() || portal.uniformHeight != dimensions.height()) {
            releaseTarget(portal);
            portal.uniformWidth = dimensions.width();
            portal.uniformHeight = dimensions.height();
        }
        portal.target = portal.fullWorld() ? targets.travel(portal.key, dimensions.width(), dimensions.height())
            : targets.scratch(dimensions.depth(), dimensions.width(), dimensions.height());
        materialContext(portal, shadedMaterials == null ? PortalTerrainMaterials.VANILLA : shadedMaterials);
        restoreRetainedMeshes(portal);
        if (portal.compositeUniform == null) {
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
        portal.environment.prepare(portal.scene.environment(), portal.scene.contentReach(), camera);
        updateCaps(portal);
        portal.drawSections.clear();
        for (Section section : orderedSections(portal)) {
            portal.drawSections.add(section);
        }
        for (Cap cap : portal.caps.values()) {
            if (!cap.section().layers.isEmpty() && portal.cullFrustum.isVisible(cap.section().bounds)) {
                portal.drawSections.add(cap.section());
            }
        }
        markAnimated(portal);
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
    }

    /** Keeps the animated textures of the sections this view draws animating (see {@link PortalSpriteActivity}). */
    private static void markAnimated(Portal portal) {
        for (Section section : portal.drawSections) {
            if (section.animated.length != 0) {
                PortalSpriteActivity.drawn(section.animated);
            }
        }
    }

    private void clearDestinationSky(Portal portal, RenderDimensions dimensions, ProjectionType projectionType) {
        try (RenderPass clear = destinationPass(portal, Optional.of(portal.environment.fogData().color))) {
        }
        RenderSystem.setProjectionMatrix(targets.projection(dimensions.depth()).getBuffer(frameProjection), projectionType);
        try (PortalDrawScope drawing = new PortalDrawScope(portal.target, portal.viewport)) {
            portal.environment.renderSky(portal.fullWorld() ? targets.travelSky(portal.key) : targets.sky(dimensions.depth()));
        }
    }

    private Matrix4f clippedProjection(Portal portal) {
        if (portal.fullWorld()) {
            return new Matrix4f(frameProjection);
        }
        return PortalProjection.clip(frameProjection, camera.viewRotationMatrix, cameraPlane(portal),
            ClientRenderAccess.zeroToOneDepth());
    }

    private Vector4f cameraPlane(Portal portal) {
        if (portal.fullWorld()) {
            return new Vector4f(0.0f);
        }
        AperturePolygon.Plane plane = portal.contentPlane();
        float side = portal.scene.geometry().frontSide() ? 1 : -1;
        return new Vector4f(side * (float) plane.x(), side * (float) plane.y(), side * (float) plane.z(),
            side * (float) plane.signedDistance(new Vec3d(camera.pos.x, camera.pos.y, camera.pos.z)));
    }

    private void drawDestinationSolid(Portal portal, PortalFeatureRenderer features) {
        drawOpaqueTerrain(portal, null);
        try (PortalDrawScope drawing = new PortalDrawScope(portal.target, portal.viewport)) {
            features.executeSolid();
        }
    }

    private void drawNestedDestinations(Portal portal, RenderDimensions dimensions) {
        int previousCeiling = recursionCeiling;
        recursionCeiling = branchCeiling(previousCeiling, dimensions.depth(), portal.scene.geometry().recursionDepth());
        try {
            Matrix4d childSpace = new Matrix4d(portal.contentToRoot)
                .mul(PortalProjection.destinationToSource(portal.scene.environment().transform()));
            for (Portal child : portals.values()) {
                if (child.scene.geometry().parentPortalKey() == portal.key && renderTree(child, childSpace, childViewport(portal, dimensions),
                    childDimensions(dimensions))) {
                    prepareComposite(child);
                    try (RenderPass pass = destinationPass(portal, Optional.empty())) {
                        composite(child, portal, pass);
                    }
                }
                camera = portal.contentCamera;
            }
        } finally {
            recursionCeiling = previousCeiling;
            camera = portal.contentCamera;
        }
    }

    private void drawDestinationTranslucent(Portal portal, PortalFeatureRenderer features) {
        drawTranslucentTerrain(portal, null);
        try (PortalDrawScope drawing = new PortalDrawScope(portal.target, portal.viewport)) {
            features.executeTranslucent();
            portal.environment.renderClouds();
        }
    }

    private RenderPass destinationPass(Portal portal, Optional<Vector4fc> clear) {
        return PortalPasses.area("Wormholes destination", portal.target, clear, portal.viewport);
    }

    private static boolean drawsLayer(Portal portal, ChunkSectionLayer layer) {
        for (Section section : portal.drawSections) {
            if (!section.failed && section.layers.containsKey(layer)) {
                return true;
            }
        }
        return false;
    }

    private void drawOpaqueTerrain(Portal portal, IrisMeshFrame frame) {
        // All layers share the transforms, including a view with only translucent terrain.
        for (Section section : portal.drawSections) {
            section.transform = PortalPasses.transform(frame == null ? terrainTransform(camera, section.key) : shaderTerrainTransform(camera, section.key));
        }
        boolean solid = drawsLayer(portal, ChunkSectionLayer.SOLID);
        boolean cutout = drawsLayer(portal, ChunkSectionLayer.CUTOUT);
        if (!solid && !cutout) {
            return;
        }
        try (RenderPass pass = frame == null ? destinationPass(portal, Optional.empty()) : shadedPass()) {
            if (solid) {
                drawTerrain(portal, frame, ChunkSectionLayer.SOLID, pass);
            }
            if (cutout) {
                drawTerrain(portal, frame, ChunkSectionLayer.CUTOUT, pass);
            }
        }
    }

    private void drawTranslucentTerrain(Portal portal, IrisMeshFrame frame) {
        if (!drawsLayer(portal, ChunkSectionLayer.TRANSLUCENT)) {
            return;
        }
        try (RenderPass pass = frame == null ? destinationPass(portal, Optional.empty()) : shadedPass()) {
            drawTerrain(portal, frame, ChunkSectionLayer.TRANSLUCENT, pass);
        }
    }

    private void drawTerrain(Portal portal, IrisMeshFrame frame, ChunkSectionLayer layer, RenderPass pass) {
        boolean reflected = reflected(portal.contentCamera);
        RenderPipeline pipeline = frame == null ? pipelines.terrain(layer, reflected, rgss) : frame.terrain(layer, reflected);
        try {
            if (pipeline == null) {
                return;
            }
            pass.setPipeline(pipeline);
            RenderSystem.bindDefaultUniforms(pass);
            pass.bindTexture("Sampler0", Minecraft.getInstance().getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).getTextureView(),
                frame == null ? terrainSampler : IrisMeshFrame.terrainSampler(anisotropy));
            pass.bindTexture("Sampler2", portal.environment.lightmap(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
            // The list is in blend order. Opaque draws benefit from early depth rejection in the opposite order.
            int count = portal.drawSections.size();
            for (int i = 0; i < count; i++) {
                Section section = portal.drawSections.get(layer == ChunkSectionLayer.TRANSLUCENT ? i : count - 1 - i);
                PortalGpuMesh mesh = section.layers.get(layer);
                if (mesh == null || section.failed) {
                    continue;
                }
                pass.setUniform("DynamicTransforms", section.transform);
                if (frame == null) {
                    pass.setUniform("Portal", sectionClip(portal, section));
                }
                if (drawSection(portal, section, mesh, pass)) {
                    terrainDraws++;
                    frameTerrainDraws++;
                    portal.lastDrawFrame = preparedFrame;
                }
            }
        } finally {
            if (frame != null) {
                frame.endTerrain();
            }
        }
    }

    private static GpuBuffer sectionClip(Portal portal, Section section) {
        if (section.clip == null) {
            AperturePolygon.Plane plane = portal.contentPlane();
            float side = portal.scene.geometry().frontSide() ? 1.0f : -1.0f;
            section.clip = uniform(portal.fullWorld() ? new Vector4f(0.0f) : new Vector4f(side * (float) plane.x(), side * (float) plane.y(), side * (float) plane.z(),
                side * (float) (plane.offset() + plane.x() * (SectionPos.x(section.key) << 4)
                    + plane.y() * (SectionPos.y(section.key) << 4) + plane.z() * (SectionPos.z(section.key) << 4))), portal.viewport);
        }
        return section.clip;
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
        Portal stream = portal;
        Cap cap = stream.caps.get(section.key);
        if (cap != null && cap.section() == section) {
            stream.caps.remove(section.key);
            closeSection(section);
            stream.orderDirty = true;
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
            BufferBuilder builder = PortalPasses.quads(allocation, DefaultVertexFormat.POSITION);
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
        portalLayer = null;
        if (layerMesh != null) {
            layerMesh.close();
            layerMesh = null;
        }
    }

    private List<Section> orderedSections(Portal portal) {
        PortalViewport crop = portal.cullFrustum == null ? null : portal.viewport;
        if (portal.orderDirty || !portal.sortView.matches(camera.pos, crop, frameProjection, camera.viewRotationMatrix)) {
            portal.sortView.set(camera.pos, crop, frameProjection, camera.viewRotationMatrix);
            portal.sortedSections.clear();
            for (Section section : portal.sections.values()) {
                if (!section.layers.isEmpty() && (portal.cullFrustum == null || portal.cullFrustum.isVisible(section.bounds))) {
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
        if (portal.affine != null) {
            ApertureDescriptor local = portal.affine.localGeometry();
            int subdivisions = PortalApertureMesh.subdivisions(requestedShapeSubdivisions(), local.apertureWidth(), local.apertureHeight());
            portal.apertureSubdivisions = subdivisions;
            portal.apertureFeather = edgeFeather();
            portal.apertureShape = portal.opening.mesh(portal.affine.localShape(), subdivisions, local.apertureMask());
            return PortalApertureMesh.shaped(portal.apertureShape, portal.affine.localAperture(), local);
        }
        if (!portal.shaped()) {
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
        portal.apertureShape = portal.opening.mesh(portal.aperture.planeShape(), subdivisions,
            portal.aperture.hasShape() ? PortalApertureMesh.renderMask(portal.geometry, portal.aperture.planeShape()) : portal.geometry.apertureMask());
        return PortalApertureMesh.shaped(portal.apertureShape, portal.aperture, portal.geometry);
    }

    private static boolean apertureSettingsCurrent(Portal portal) {
        if (!portal.apertureReady) {
            return true;
        }
        ApertureDescriptor geometry = portal.affine == null ? portal.geometry : portal.affine.localGeometry();
        if (portal.affine == null && !portal.aperture.hasShape()) {
            return true;
        }
        return portal.apertureSubdivisions == PortalApertureMesh.subdivisions(requestedShapeSubdivisions(),
            geometry.apertureWidth(), geometry.apertureHeight()) && portal.apertureFeather == edgeFeather();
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
        return PortalPasses.transform(modelView);
    }

    static DynamicUniforms.Transform terrainTransform(CameraRenderState camera, long sectionKey) {
        Vector3f offset = new Vector3f((float) ((SectionPos.x(sectionKey) << 4) - camera.pos.x),
            (float) ((SectionPos.y(sectionKey) << 4) - camera.pos.y), (float) ((SectionPos.z(sectionKey) << 4) - camera.pos.z));
        return new DynamicUniforms.Transform(camera.viewRotationMatrix, WHITE, offset, IDENTITY_TEXTURE);
    }

    static DynamicUniforms.Transform shaderTerrainTransform(CameraRenderState camera, long sectionKey) {
        Matrix4f modelView = new Matrix4f(camera.viewRotationMatrix).translate(
            (float) ((SectionPos.x(sectionKey) << 4) - camera.pos.x),
            (float) ((SectionPos.y(sectionKey) << 4) - camera.pos.y),
            (float) ((SectionPos.z(sectionKey) << 4) - camera.pos.z));
        return new DynamicUniforms.Transform(modelView, WHITE, new Vector3f(), IDENTITY_TEXTURE);
    }

    static GpuBuffer compositeUniform(PortalViewport viewport) {
        return uniform(new Vector4f(0.0f), viewport);
    }

    private static GpuBuffer uniform(Vector4f plane, PortalViewport viewport) {
        ByteBuffer data = MemoryUtil.memAlloc(48);
        try {
            data.putFloat(plane.x).putFloat(plane.y).putFloat(plane.z).putFloat(plane.w);
            data.putFloat(viewport.width()).putFloat(viewport.height()).putFloat(viewport.x()).putFloat(viewport.y());
            boolean zeroToOne = ClientRenderAccess.zeroToOneDepth();
            data.putFloat(zeroToOne ? 1.0f : 0.5f).putFloat(zeroToOne ? 0.0f : 0.5f).putFloat(0.0f).putFloat(0.0f).flip();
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
        portal.target = null;
        portal.orderDirty = true;
        if (portal.compositeUniform != null) {
            portal.compositeUniform.close();
            portal.compositeUniform = null;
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
        if (section.clip != null) {
            section.clip.close();
            section.clip = null;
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

    /**
     * Keeps a cap for every built section the view's clip plane crosses inside its aperture: drops caps whose section or
     * plane is gone, and builds again those whose section mesh or plane changed, showing the old cap until then.
     */
    private void updateCaps(Portal portal) {
        PortalCut cut = portalCut(portal);
        if (!Objects.equals(cut, portal.cut)) {
            portal.cut = cut;
            portal.cutSections = cut == null ? new LongArrayList() : cut.sections();
        }
        for (Iterator<Long2ObjectMap.Entry<Cap>> iterator = portal.caps.long2ObjectEntrySet().iterator(); iterator.hasNext();) {
            Long2ObjectMap.Entry<Cap> entry = iterator.next();
            Section basis = portal.sections.get(entry.getLongKey());
            if (cut == null || basis == null || basis.layers.isEmpty() || !portal.cutSections.contains(entry.getLongKey())) {
                closeSection(entry.getValue().section());
                iterator.remove();
            }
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
            || portal.sections.get(completion.key()) == null) {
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
        portal.orderDirty = true;
    }

    private void closeCaps(Portal portal) {
        for (Cap cap : portal.caps.values()) {
            closeSection(cap.section());
        }
        portal.caps.clear();
        portal.cut = null;
        portal.cutSections = new LongArrayList();
    }

    /** Drops a section's meshes and clip; they close once no draw list of this frame can still hold them. */
    private void closeSection(Section section) {
        section.transform = null;
        for (PortalGpuMesh mesh : section.layers.values()) {
            gpuBytes -= mesh.bytes();
            retiredMeshes.retire(mesh, preparedFrame);
        }
        if (section.clip != null) {
            retiredMeshes.retire(section.clip, preparedFrame);
        }
    }

    private void closeRetiredMeshes() {
        retiredMeshes.closeBefore(preparedFrame);
    }

    /** A section's cut cap, built from the section mesh it sits in and the plane it caps. */
    private record Cap(Section section, Section basis, PortalCut cut) {
    }

    private record CapCompletion(Portal portal, long key, Section basis, PortalCut cut, int generation, PortalSectionMesh mesh, Throwable failure) {
    }

    private record MeshCompletion(Portal portal, long key, long revision, int generation, PortalScene.MeshIdentity identity, PortalSectionMesh mesh, Throwable failure) {
    }

    private record RenderDimensions(int width, int height, int depth) {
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
        private int uniformWidth;
        private int uniformHeight;
        private AperturePolygon aperture;
        private AffinePortalSurface affine;
        private AABB bounds;
        private final Long2ObjectOpenHashMap<Section> sections = new Long2ObjectOpenHashMap<>();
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
        private final Long2ObjectOpenHashMap<Cap> caps = new Long2ObjectOpenHashMap<>();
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
        private TextureTarget target;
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
        private GpuBufferSlice compositeTransform;
        private StyleSurface surface;
        /** Drawn from its style surface this frame. */
        private boolean styled;
        private long surfaceFrame = -1L;

        private boolean fullWorld() {
            return affine == null && scene.fullWorld();
        }

        private boolean shaped() {
            return opening.active() || affine != null || aperture.hasShape();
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
            updateGeometry();
        }

        private boolean visibleIn(PortalViewSelection.Camera camera) {
            return affine == null ? PortalViewSelection.visible(placed, camera)
                : PortalViewSelection.beyondExit(affine.localAperture(), affine.meshToSource(), camera);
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
            for (Section section : sections.values()) {
                if (section.clip != null) {
                    section.clip.close();
                    section.clip = null;
                }
            }
        }

        private void updateGeometry() {
            geometry = scene.geometry();
            placed = PortalSurface.of(geometry);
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
        private GpuBuffer clip;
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
