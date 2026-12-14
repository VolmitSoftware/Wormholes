package art.arcane.wormholes.modded.client.render;

import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.wormholes.modded.client.PortalOpening;
import art.arcane.optics.aperture.AperturePolygon;
import art.arcane.optics.frame.Frame;
import art.arcane.optics.frame.Similarity;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.render.ViewResolution;
import art.arcane.optics.shape.ShapeMesh;
import art.arcane.optics.stream.EnvironmentState;
import art.arcane.optics.stream.ViewStreamMessage;
import art.arcane.wormholes.modded.client.ClientMeshWorld;
import art.arcane.wormholes.modded.client.ClientRenderAccess;
import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.client.WormholesClientConfig;
import art.arcane.wormholes.modded.client.render.dh.DhPortalRendering;
import art.arcane.wormholes.modded.client.render.iris.IrisShadedViews;
import art.arcane.wormholes.modded.client.render.stencil.FrameCamera;
import art.arcane.wormholes.modded.client.render.stencil.PortalLayerMath;
import art.arcane.wormholes.modded.client.render.stencil.PortalSurface;
import art.arcane.wormholes.modded.client.render.stencil.PortalViewSelection;
import art.arcane.wormholes.portal.ApertureKind;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.shaders.Uniform;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexSorting;
import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongPredicate;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4d;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector4d;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

/**
 * Streamed-mesh portal path ({@code MESH_RENDER}, {@code LOCAL_MESH}, {@code PLATES}): meshes server-sent
 * {@link PortalScene} sections into GPU meshes, renders each visible portal into its own target with its own camera
 * and projection, and composites it through the aperture: first into a full-screen layer that keeps each aperture's
 * depth, then the layer into the main target. Nested portals render into deeper scratch targets and composite into
 * their parent's target.
 */
public final class ClientPortalRenderer {
    private static final Logger LOGGER = LogUtils.getLogger();
    static final long RETRY_NANOS = 5_000_000_000L;
    private static final long SECTION_FAILURE_LOG_NANOS = 1_000_000_000L;
    private static final long BUILD_DISPATCH_NANOS = 2_000_000L;
    private static final List<RenderType> OPAQUE_LAYERS = List.of(RenderType.solid(), RenderType.cutoutMipped(), RenderType.cutout());
    private static final List<RenderType> TRANSLUCENT_LAYERS = List.of(RenderType.translucent(), RenderType.tripwire());
    private static final Comparator<Section> FARTHER_SECTION_FIRST = Comparator.comparingDouble((Section section) -> section.sortDistance).reversed();
    private static final double SECTION_HALF_DIAGONAL = 8.0D * Math.sqrt(3.0D) + 0.5D;
    static final int MESH_WORKERS = Math.max(1, Math.min(Runtime.getRuntime().availableProcessors() - 2, 6));
    /** Completions are drained once a frame, so each worker keeps a second job queued behind the one it is meshing. */
    static final int BUILD_SLOTS = MESH_WORKERS * 2;
    private static final ThreadFactory MESHER_THREADS = Thread.ofPlatform().daemon().name("Wormholes portal mesher ", 1).factory();
    private static final ClientPortalRenderer INSTANCE = new ClientPortalRenderer();
    private final Int2ObjectOpenHashMap<Portal> portals = new Int2ObjectOpenHashMap<>();
    private final ExecutorService compiler = Executors.newFixedThreadPool(MESH_WORKERS, task -> {
        Thread thread = MESHER_THREADS.newThread(task);
        thread.setPriority(Thread.NORM_PRIORITY - 1);
        return thread;
    });
    private final LongArrayList selectionMoved = new LongArrayList();
    private final FrameRetirement<PortalGpuMesh> retiredMeshes = new FrameRetirement<>();
    private final ConcurrentLinkedQueue<MeshCompletion> meshCompletions = new ConcurrentLinkedQueue<>();
    private final List<Portal> visible = new ArrayList<>();
    private final List<Portal> buildDemand = new ArrayList<>();
    private int frameWidth;
    private int frameHeight;
    private PortalViewCamera camera;
    private PortalViewCamera rootCamera;
    private FrameCamera rootFrame;
    private ClientLevel frameLevel;
    private final PortalRenderTargets targets = new PortalRenderTargets();
    private TextureTarget portalLayer;
    /** The screen area the root views cover this frame; the layer composite draws nothing outside it. */
    private PortalViewport layerBounds;
    private PortalGpuMesh layerMesh;
    private PortalMeshPool.Batch terrainBatch;
    private final Matrix4f frameProjection = new Matrix4f();
    private int pendingBuilds;
    private long sectionBuildFailures;
    private long lastSectionFailureLog;
    private int residentBuilds;
    private int lastBuildPortal;
    private long buildBudgetNanos = BUILD_DISPATCH_NANOS;
    private long retainedSequence;
    private long gpuBytes;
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
    private BakedModel models;
    private boolean ambientOcclusion;
    private int recursionCeiling = PortalRenderTargets.DEPTHS;
    private boolean shadedPending;
    private boolean shadedFrame;
    private IrisShadedViews.Frame shadedView;

    private ClientPortalRenderer() {
    }

    public static ClientPortalRenderer instance() {
        return INSTANCE;
    }

    /** Whether streamed views are shaded by the active shader pipeline. They are not on 1.20.1: a shader pack composites them unshaded after its final pass. */
    public boolean streamedShadingActive() {
        return false;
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

    /** Streamed views drawn last frame. */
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
                              int meshSections, int unavailablePortals, long lastAffineRevision) {
    }

    /** The aperture shape of a streamed portal, or {@code null}. */
    public ShapeMesh apertureShape(int portalKey) {
        Portal portal = portals.get(portalKey);
        return portal == null || portal.apertureMesh == null ? null : portal.apertureShape;
    }

    /** Whether the streamed portal can render now. */
    public boolean available(int portalKey) {
        Portal portal = portals.get(portalKey);
        if (portal == null || !sourceCurrent(portal.scene, activeLevel())) {
            return false;
        }
        retry(portal, System.nanoTime());
        return portal.active;
    }

    /** Whether a streamed view covers the vanilla end portal surface at {@code position}. */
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

    /** Receives the main view projection for this frame. */
    public void captureProjection(Matrix4f projection) {
        if (!StreamedViewHost.nested()) {
            frameProjection.set(projection);
        }
    }

    public void replaceScene(int portalKey, PortalScene scene) {
        remove(portalKey);
        portals.put(portalKey, new Portal(portalKey, scene));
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
        if (!changed) {
            if (!apertureSettingsCurrent(portal)) {
                closeAperture(portal);
            }
            return;
        }
        portal.updateGeometry();
        closeAperture(portal);
        portal.parentClip = null;
    }

    public void remove(int portalKey) {
        Portal removed = portals.remove(portalKey);
        if (removed != null) {
            removed.active = false;
            release(removed);
        }
        if (PortalShaderScope.irisPresent()) {
            IrisShadedViews.forget(portalKey);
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
        if (PortalShaderScope.irisPresent()) {
            IrisShadedViews.clear();
        }
        clearRetainedMeshes();
        finishBuilds();
        retiredMeshes.closeAll();
        visible.clear();
        buildDemand.clear();
        residentBuilds = 0;
        lastBuildPortal = 0;
        buildBudgetNanos = BUILD_DISPATCH_NANOS;
    }

    /**
     * Marks a streamed section changed or removed, or a neighbour whose mesh read the change. A neighbour without a mesh,
     * built or building, is left alone: it reads current content whenever it is meshed.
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

    /** Records whether a resident section holds mesh bytes, which a view camera moving away releases. */
    private static void held(Portal portal, Section section) {
        if (section.layers.isEmpty()) {
            portal.held.remove(section.key);
        } else {
            portal.held.add(section.key);
        }
    }

    /** The game's resources finished reloading; the shaders come back through {@link PortalShaders}. */
    public void resourcesReady() {
        RenderSystem.assertOnRenderThread();
        resourceReload();
    }

    public void resourceReload() {
        invalidateMeshes();
    }

    public void close() {
        RenderSystem.assertOnRenderThread();
        clear();
    }

    /** Uploads finished background mesh builds. */
    public void finishBuilds() {
        MeshCompletion completion;
        while ((completion = meshCompletions.poll()) != null) {
            finish(completion.portal(), completion.key(), completion.revision(), completion.generation(), completion.identity(),
                completion.mesh(), completion.failure());
        }
    }

    /** Drops per-frame state when a frame is skipped. */
    public void discardFrame() {
        shadedPending = false;
        visible.clear();
        buildDemand.clear();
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
        return !StreamedViewHost.nested() && (client == null
            || client.viewsAttachedTo(activeLevel()) && !client.seamlessTravel().view().active());
    }

    private boolean frameCurrent() {
        if (StreamedViewHost.nested()) {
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
        return true;
    }

    /** Selects visible streamed views and renders them into their targets and the aperture layer. */
    public void prepare(FrameCamera frame) {
        if (StreamedViewHost.shadowPass()) {
            return;
        }
        if (!streamedContext()) {
            if (!StreamedViewHost.nested()) {
                discardFrame();
                retiredMeshes.closeAll();
            }
            return;
        }
        preparedFrame++;
        if (!StreamedViewHost.nested()) {
            retiredMeshes.closeBefore(preparedFrame);
        }
        frameTerrainDraws = 0L;
        frameLevel = activeLevel();
        finishBuilds();
        frameProjection.set(frame.projection());
        rootFrame = frame;
        camera = PortalViewCamera.of(frame);
        rootCamera = camera;
        visible.clear();
        buildDemand.clear();
        try {
            retryUnavailable(System.nanoTime());
            if (!hasActivePortals() || !PortalShaders.streamedReady()) {
                releaseFrameTargets();
                return;
            }
            if (shadedViewsAvailable()) {
                shadedPending = true;
                return;
            }
            try (PortalGlScope scope = new PortalGlScope()) {
                prepareFrame(scope);
            }
        } catch (RuntimeException failure) {
            failFrame(failure);
        } finally {
            buildDemand.clear();
            camera = rootCamera;
        }
    }

    private void invalidateMeshes() {
        clearRetainedMeshes();
        buildDemand.clear();
        releaseFrameTargets();
        for (Portal portal : portals.values()) {
            portal.generation++;
            release(portal);
            for (LongIterator iterator = portal.scene.sectionKeys().iterator(); iterator.hasNext();) {
                markDirty(portal, iterator.nextLong(), false);
            }
        }
        clearRetainedMeshes();
        models = null;
    }

    private boolean hasActivePortals() {
        for (Portal portal : portals.values()) {
            if (portal.active && sourceCurrent(portal.scene, activeLevel())) {
                return true;
            }
        }
        return false;
    }

    private void prepareFrame(PortalGlScope scope) {
        buildBudgetNanos = BUILD_DISPATCH_NANOS;
        Minecraft minecraft = Minecraft.getInstance();
        BakedModel currentModels = minecraft.getModelManager().getMissingModel();
        boolean currentAmbientOcclusion = Minecraft.useAmbientOcclusion();
        if (models != currentModels || currentAmbientOcclusion != ambientOcclusion) {
            invalidateMeshes();
            models = currentModels;
            ambientOcclusion = currentAmbientOcclusion;
        }
        reachSections = minecraft.options.getEffectiveRenderDistance();
        RenderTarget main = ClientRenderAccess.mainTarget(minecraft);
        frameWidth = main.width;
        frameHeight = main.height;
        RenderDimensions dimensions = new RenderDimensions(main.width, main.height, 0);
        portalLayer = null;
        layerBounds = null;
        if (layerMesh == null) {
            layerMesh = fullscreenMesh();
        }
        for (Portal portal : portals.values()) {
            portal.advanceOpening();
            portal.rendered = false;
            portal.rendering = false;
            portal.target = null;
        }
        for (Portal portal : portals.values()) {
            if (sourceCurrent(portal.scene, minecraft.level) && PortalScene.streamedRoot(portal.scene)
                && renderTree(portal, new Matrix4d(), null, dimensions)) {
                if (portalLayer == null) {
                    portalLayer = targets.layer(main.width, main.height);
                    portalLayer.setClearColor(0.0F, 0.0F, 0.0F, 0.0F);
                    portalLayer.clear(Minecraft.ON_OSX);
                }
                visible.add(portal);
                layerBounds = layerBounds == null ? portal.viewport : layerBounds.union(portal.viewport);
                portalLayer.bindWrite(true);
                composite(portal, null, frameProjection);
            }
        }
        dispatchBuilds();
        for (Portal portal : portals.values()) {
            if (!portal.rendered) {
                releaseTarget(portal);
            }
        }
        scope.rebindOuter();
        this.camera = rootCamera;
    }

    /** Whether {@code parentKey} has streamed children to draw at {@code depth}. */
    public boolean nestedViews(int parentKey, ClientLevel home, int depth, int ceiling) {
        Portal parent = portals.get(parentKey);
        if (parent == null || !sourceCurrent(parent.scene, home) || depth >= ceiling || !PortalShaders.streamedReady()) {
            return false;
        }
        for (Portal portal : portals.values()) {
            if (streamedChild(portal.scene.geometry(), parentKey, depth, ceiling, StreamedViewHost.claimsChild(portal.key))
                && portal.active && sourceCurrent(portal.scene, home) && portal.scene.environment() != null) {
                return true;
            }
        }
        return false;
    }

    static boolean streamedChild(ApertureDescriptor geometry, int parentKey, int depth, int ceiling, boolean nativeChild) {
        return parentKey != 0 && geometry.parentPortalKey() == parentKey && depth < Math.min(ceiling, PortalRenderTargets.DEPTHS)
            && !nativeChild;
    }

    /** Renders streamed children of a stencil view from inside that view's layer, compositing into the bound target. */
    public void renderNested(int parentKey, ClientLevel home, FrameCamera parentCamera, Matrix4fc projection, int depth, int ceiling) {
        if (!nestedViews(parentKey, home, depth, ceiling) || frameLevel != home) {
            return;
        }
        PortalViewCamera previousCamera = camera;
        PortalViewCamera previousRoot = rootCamera;
        FrameCamera previousFrame = rootFrame;
        Matrix4f previousProjection = new Matrix4f(frameProjection);
        int previousCeiling = recursionCeiling;
        List<Portal> previousDemand = List.copyOf(buildDemand);
        try (PortalGlScope scope = new PortalGlScope()) {
            rootFrame = parentCamera;
            rootCamera = PortalViewCamera.of(parentCamera);
            camera = rootCamera;
            frameProjection.set(projection);
            recursionCeiling = Math.min(ceiling, PortalRenderTargets.DEPTHS);
            buildDemand.clear();
            RenderTarget main = ClientRenderAccess.mainTarget(Minecraft.getInstance());
            renderNestedContent(parentKey, new RenderDimensions(main.width, main.height, depth), scope);
            dispatchBuilds();
        } finally {
            buildDemand.clear();
            buildDemand.addAll(previousDemand);
            recursionCeiling = previousCeiling;
            frameProjection.set(previousProjection);
            rootCamera = previousRoot;
            rootFrame = previousFrame;
            camera = previousCamera;
        }
    }

    private void renderNestedContent(int parentKey, RenderDimensions dimensions, PortalGlScope scope) {
        for (Portal portal : portals.values()) {
            if (!streamedChild(portal.scene.geometry(), parentKey, dimensions.depth(), recursionCeiling,
                StreamedViewHost.claimsChild(portal.key))) {
                continue;
            }
            resetBranch(portal, dimensions.depth());
            boolean rendered = renderTree(portal, new Matrix4d(), null, dimensions);
            if (rendered) {
                scope.rebindOuter();
                composite(portal, null, frameProjection);
            }
            camera = rootCamera;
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

    /** Whether a shader pack can shade streamed views this frame; they are then drawn after its final pass. */
    private static boolean shadedViewsAvailable() {
        return StreamedViewHost.shaderPack() && PortalShaderScope.irisPresent() && IrisShadedViews.available();
    }

    /** Whether any view must be drawn by the stencil renderer's deferred layers. Never on 1.20.1; see {@link #compositeAfterShaders()}. */
    public boolean shadedViews() {
        return false;
    }

    public void renderShadedViews() {
    }

    static int branchCeiling(int inherited, int depth, int requested) {
        return Math.min(inherited, depth + Math.max(1, requested));
    }

    /** Composites prepared streamed views into the bound (main) target through their apertures. */
    public void composite(PoseStack poseStack, Matrix4f projection) {
        if (StreamedViewHost.shadowPass() || StreamedViewHost.shaderPack() || !frameCurrent()) {
            return;
        }
        compositeLayer();
    }

    /**
     * Once a shader pack's final pass has written the main image, renders the views deferred by {@link #prepare} through
     * their own shader pipelines and composites every view into the main target.
     */
    public void compositeAfterShaders() {
        if (StreamedViewHost.nested() || !StreamedViewHost.shaderPack()) {
            shadedPending = false;
            return;
        }
        if (shadedPending) {
            shadedPending = false;
            if (!frameCurrent()) {
                return;
            }
            try (PortalGlScope scope = new PortalGlScope()) {
                // The pack's final pass leaves depth writes off, which would skip the depth clears of the view targets.
                IrisShadedViews.forceDepthWrites();
                RenderSystem.enableDepthTest();
                shadedFrame = true;
                prepareFrame(scope);
            } catch (RuntimeException failure) {
                failFrame(failure);
            } finally {
                shadedFrame = false;
                camera = rootCamera;
            }
        }
        if (!frameCurrent() || layerMesh == null || visible.isEmpty() || portalLayer == null) {
            return;
        }
        try (PortalGlScope scope = new PortalGlScope()) {
            ClientRenderAccess.mainTarget(Minecraft.getInstance()).bindWrite(true);
            compositeLayer();
        }
    }

    private void compositeLayer() {
        try {
            if (layerMesh == null || visible.isEmpty() || portalLayer == null) {
                return;
            }
            ShaderInstance shader = PortalShaders.get(PortalShaders.LAYER);
            if (shader == null) {
                return;
            }
            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL11C.GL_LEQUAL);
            RenderSystem.depthMask(true);
            RenderSystem.disableCull();
            shader.setSampler("Sampler0", portalLayer.getColorTextureId());
            shader.setSampler("Sampler1", portalLayer.getDepthTextureId());
            if (shader.SCREEN_SIZE != null) {
                shader.SCREEN_SIZE.set((float) portalLayer.width, (float) portalLayer.height);
            }
            shader.apply();
            int viewportX = GlStateManager.Viewport.x();
            int viewportY = GlStateManager.Viewport.y();
            int viewportWidth = GlStateManager.Viewport.width();
            int viewportHeight = GlStateManager.Viewport.height();
            PortalViewport covered = layerBounds == null ? null
                : layerBounds.intersect(new PortalViewport(viewportX, viewportY, viewportWidth, viewportHeight));
            if (covered != null) {
                // The layer shader reads by window position, so a smaller viewport only skips pixels no view covers.
                RenderSystem.viewport(covered.x(), covered.y(), covered.width(), covered.height());
                layerMesh.drawApplied();
                RenderSystem.viewport(viewportX, viewportY, viewportWidth, viewportHeight);
            }
            shader.clear();
            RenderSystem.depthFunc(GL11C.GL_LEQUAL);
            RenderSystem.enableCull();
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
        } catch (RuntimeException failure) {
            failFrame(failure);
        } finally {
            camera = rootCamera;
        }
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
        if (!portal.toRoot.equals(toRoot)) {
            portal.parentClip = null;
        }
        if (toRoot.equals(new Matrix4d()) && StreamedViewHost.nested()) {
            portal.updateAffine();
            if (portal.affine == null && !StreamedViewHost.visible(PortalSurface.of(portal.geometry), rootFrame)) {
                return false;
            }
            PortalViewport enclosing = viewport(StreamedViewHost.window(rootFrame), dimensions.width(), dimensions.height());
            parentViewport = parentViewport == null ? enclosing : enclosing == null ? null : parentViewport.intersect(enclosing);
            if (parentViewport == null) {
                return false;
            }
        }
        StreamDemand demand = selectPortal(portal, rootCamera, toRoot, frameProjection, parentViewport, dimensions);
        if (demand == null) {
            return false;
        }
        portal.toRoot.set(toRoot);
        portal.contentToRoot.set(demand.contentToRoot());
        portal.camera = demand.camera();
        portal.contentCamera = demand.contentCamera();
        portal.viewport = demand.viewport();
        camera = portal.contentCamera;
        portal.rendering = true;
        renderPortal(portal, dimensions);
        portal.rendering = false;
        portal.rendered = true;
        recovered(portal, Failure.FRAME);
        return true;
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
     * Draws {@code portal}'s aperture into the bound target, sampling the portal's own view. {@code parent} is the view the
     * aperture is seen through (its plane clips the child), or {@code null} for a root view.
     */
    private void composite(Portal portal, Portal parent, Matrix4fc projection) {
        if (portal.target == null || portal.apertureMesh == null) {
            return;
        }
        camera = portal.camera;
        boolean shaped = portal.shaped();
        ShaderInstance shader = PortalShaders.get(shaped ? PortalShaders.COMPOSITE_SHAPE : PortalShaders.COMPOSITE);
        if (shader == null) {
            return;
        }
        Matrix4f modelView = portal.affine == null ? apertureTransform(portal.scene.geometry()) : affineApertureView(portal);
        Vector4f clip = parent == null ? new Vector4f(0.0F) : parentClip(portal, parent);
        RenderSystem.enableDepthTest();
        RenderSystem.depthFunc(GL11C.GL_LEQUAL);
        RenderSystem.depthMask(true);
        RenderSystem.disableCull();
        shader.MODEL_VIEW_MATRIX.set(modelView);
        shader.PROJECTION_MATRIX.set(new Matrix4f(projection));
        shader.safeGetUniform("ClipPlane").set(clip.x, clip.y, clip.z, clip.w);
        shader.safeGetUniform("TargetSize").set((float) portal.imageWidth, (float) portal.imageHeight, 0.0F, 0.0F);
        shader.setSampler("Sampler0", portal.target.getColorTextureId());
        shader.apply();
        portal.apertureMesh.drawApplied();
        shader.clear();
        if (portal.lastDrawFrame == preparedFrame) {
            portal.lastCompositeFrame = preparedFrame;
        }
        ShaderInstance feather = PortalShaders.get(PortalShaders.FEATHER);
        if (shaped && portal.apertureFeather > 0.0F && feather != null) {
            EnvironmentState.Color color = portal.scene.environment().fog().color();
            feather.MODEL_VIEW_MATRIX.set(modelView);
            feather.PROJECTION_MATRIX.set(new Matrix4f(projection));
            feather.safeGetUniform("ClipPlane").set(clip.x, clip.y, clip.z, clip.w);
            feather.safeGetUniform("FeatherColor").set(color.red(), color.green(), color.blue(), 1.0F);
            feather.safeGetUniform("FeatherShape").set(portal.apertureFeather, 0.0F, 0.0F, 0.0F);
            feather.apply();
            portal.apertureMesh.drawApplied();
            feather.clear();
        }
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
        RenderSystem.defaultBlendFunc();
    }

    private static Vector4f parentClip(Portal portal, Portal parent) {
        if (portal.parentClip != null && portal.parentClipGeometry == parent.scene.geometry()
            && portal.parentClipAffine == parent.scene.affine() && portal.parentClipToRoot.equals(parent.toRoot)) {
            return portal.parentClip;
        }
        portal.parentClipGeometry = parent.scene.geometry();
        portal.parentClipAffine = parent.scene.affine();
        portal.parentClipToRoot.set(parent.toRoot);
        AperturePolygon.Plane plane = parent.sourcePlane();
        float side = parent.scene.geometry().frontSide() ? 1 : -1;
        Matrix4d childToParent = new Matrix4d(parent.toRoot).invert().mul(portal.toRoot);
        if (portal.affine != null) {
            childToParent.mul(portal.affine.meshToSource());
        }
        Vector4d transformed = childToParent.transpose().transform(new Vector4d(plane.x(), plane.y(), plane.z(), plane.offset()));
        double offset = portal.affine == null ? transformed.w + transformed.x * portal.scene.geometry().originX()
            + transformed.y * portal.scene.geometry().originY() + transformed.z * portal.scene.geometry().originZ() : transformed.w;
        portal.parentClip = new Vector4f(side * (float) transformed.x, side * (float) transformed.y, side * (float) transformed.z,
            side * (float) offset);
        return portal.parentClip;
    }

    private void maintain(Portal portal) {
        int cameraSectionX = camera.blockPos().getX() >> 4;
        int cameraSectionY = camera.blockPos().getY() >> 4;
        int cameraSectionZ = camera.blockPos().getZ() >> 4;
        long cameraSection = SectionPos.asLong(cameraSectionX, cameraSectionY, cameraSectionZ);
        if (portal.cameraSection != cameraSection) {
            portal.cameraSection = cameraSection;
            releaseBeyondReach(portal);
        }
        long content = portal.scene.contentRevision();
        if (portal.reconcile || content < 0L || content != portal.reconciledContent || portal.scene != portal.reconciledScene) {
            reconcile(portal);
            portal.reconcile = false;
            portal.reconciledContent = content;
            portal.reconciledScene = portal.scene;
        }
        if (selectNextSection(portal) || !portal.cheap.isEmpty()) {
            buildDemand.add(portal);
        }
    }

    /**
     * Queues the scene's sections that have no mesh, built or building, and forgets the sections the scene lost: their
     * meshes and their places in the queue.
     */
    private void reconcile(Portal portal) {
        LongArrayList dropped = selectionMoved;
        dropped.clear();
        for (LongIterator iterator = portal.dirty.iterator(); iterator.hasNext();) {
            long key = iterator.nextLong();
            if (portal.scene.revision(key) < 0 && !portal.scene.refreshing(key)) {
                dropped.add(key);
            }
        }
        for (int index = 0; index < dropped.size(); index++) {
            clearDirty(portal, dropped.getLong(index));
        }
        dropped.clear();
        for (LongIterator iterator = portal.scene.sectionKeys().iterator(); iterator.hasNext();) {
            long key = iterator.nextLong();
            if (!portal.sections.containsKey(key) && !portal.building.contains(key) && !portal.dirty.contains(key)) {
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
                occlude(portal, key, PortalOcclusionWalk.OPEN);
                portal.orderDirty = true;
            }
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
        PortalViewCamera previous = camera;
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
        return context == null ? null : retainedMeshes.get(new RetainedMeshKey(context, key));
    }

    private void schedule(Portal portal, long key) {
        if (portal.scene.empty(key)) {
            clearDirty(portal, key);
            portal.held.remove(key);
            Section previous = portal.sections.put(key, new Section(key, portal.scene.revision(key)));
            if (previous != null) {
                closeSection(previous);
            }
            occlude(portal, key, PortalOcclusionWalk.OPEN);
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
        BlockRenderDispatcher blocks = Minecraft.getInstance().getBlockRenderer();
        long revision = portal.scene.revision(key);
        int generation = portal.generation;
        clearDirty(portal, key);
        portal.building.add(key);
        pendingBuilds++;
        residentBuilds = portal.sections.containsKey(key) ? Math.min(3, residentBuilds + 1) : 0;
        lastBuildPortal = portal.key;
        CompletableFuture.supplyAsync(() -> PortalSectionMesh.compile(key, world, blocks), compiler)
            .whenComplete((mesh, failure) -> meshCompletions.add(new MeshCompletion(portal, key, revision, generation, identity, mesh, failure)));
    }

    private void finish(Portal portal, long key, long revision, int generation, PortalScene.MeshIdentity identity, PortalSectionMesh mesh,
                        Throwable failure) {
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
            section.visibility = mesh.visibility();
            occlude(portal, key, section.visibility);
            Section previous = portal.sections.put(key, section);
            portal.orderDirty = true;
            if (previous != null) {
                closeSection(previous);
            }
            for (Map.Entry<RenderType, PortalGpuMesh> entry : mesh.upload().entrySet()) {
                section.layers.put(entry.getKey(), entry.getValue());
                gpuBytes += entry.getValue().bytes();
            }
            held(portal, section);
            if (currentRevision == revision && !portal.dirty.contains(key)) {
                section.identity = identity;
            }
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

    private Vec3 eye(Portal portal) {
        return (portal.contentCamera == null ? rootCamera : portal.contentCamera).pos();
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

    private void renderPortal(Portal portal, RenderDimensions dimensions) {
        prepareDestination(portal, dimensions);
        maintain(portal);
        Matrix4f clippedProjection = clippedProjection(portal);
        PortalGlScope.inner();
        if (shadedFrame && dimensions.depth() == 0) {
            TextureTarget full = portal.target;
            ViewResolution resolution = viewResolution();
            int width = resolution.size(dimensions.width(), 0, true);
            int height = resolution.size(dimensions.height(), 0, true);
            if (width != dimensions.width() || height != dimensions.height()) {
                portal.target = portal.fullWorld() ? targets.shadedTravel(portal.key, width, height) : targets.shaded(width, height);
            }
            if (renderShadedPortal(portal, dimensions, clippedProjection)) {
                camera = portal.camera;
                return;
            }
            portal.target = full;
        }
        bindDestination(portal);
        clearDestinationSky(portal);
        if (dimensions.depth() == 0 && !StreamedViewHost.shaderPack()) {
            drawLods(portal, lodLevel(portal), false, false);
            // Distant Horizons turns the scissor test off behind the game's state cache.
            RenderSystem.disableScissor();
            bindDestination(portal);
        }
        RenderSystem.setProjectionMatrix(clippedProjection, VertexSorting.DISTANCE_TO_ORIGIN);
        portal.environment.applyFog();
        boolean reflected = portal.contentCamera.reflected();
        for (RenderType layer : OPAQUE_LAYERS) {
            drawTerrain(portal, layer, reflected);
        }
        try (PortalLightmapScope lightmap = new PortalLightmapScope(portal.environment.lightmap())) {
            targets.features(dimensions.depth()).render(portal.scene, camera, portal.cullFrustum);
            recovered(portal, Failure.FEATURES);
        } catch (RuntimeException failure) {
            LOGGER.debug("Streamed portal {} features failed", portal.key, failure);
            portal.failure = portal.failure == null ? Failure.FEATURES : portal.failure;
        }
        drawNestedDestinations(portal, dimensions, clippedProjection);
        bindDestination(portal);
        RenderSystem.setProjectionMatrix(clippedProjection, VertexSorting.DISTANCE_TO_ORIGIN);
        portal.environment.applyFog();
        for (RenderType layer : TRANSLUCENT_LAYERS) {
            drawTerrain(portal, layer, reflected);
        }
        portal.environment.renderClouds(clippedProjection, PortalSkyPass.PLAIN);
        RenderSystem.disableScissor();
        camera = portal.camera;
    }

    /**
     * Draws a root view through its own shader pipeline: the pack lights the destination terrain and features, and its
     * final pass writes the view's target. Views nested inside it are drawn unshaded and composited over the result.
     * Returns false, having drawn nothing, when the view must be drawn unshaded.
     */
    private boolean renderShadedPortal(Portal portal, RenderDimensions dimensions, Matrix4f clippedProjection) {
        PortalEnvironment.Fog fog = portal.environment.fog();
        EnvironmentState.World world = portal.scene.environment().world();
        String dimension = world == null || world.dimensionKey() == null ? frameLevel.dimension().location().toString() : world.dimensionKey();
        WormholesClient client = WormholesClient.instance();
        ClientLevel destination = client == null || dimension.equals(frameLevel.dimension().location().toString()) ? null
            : client.seamlessTravel().residents().level(dimension);
        // The streamed shaders discard where the camera plane is positive; gl_ClipDistance keeps the positive side.
        Vector4f clipPlane = portal.fullWorld() ? null : PortalLayerMath.clipPlane(PortalLayerMath.viewPlane(
            new Vector4d(cameraPlane(portal)).negate(), new Vec3d(0.0D, 0.0D, 0.0D), camera.viewRotation()), frameProjection);
        // The pack's sun, sky and lighting directions follow its model-view, so it is the camera turned into the
        // destination's world; the view's geometry is drawn in source space with the camera's own rotation.
        IrisShadedViews.Frame frame = IrisShadedViews.open(portal.key, dimension, destination,
            world == null ? null : world.biomeKey(), portal.target, portal.environment.view(),
            frameProjection, clippedProjection, clipPlane, fog.color().x, fog.color().y, fog.color().z, rootFrame.partialTicks());
        if (frame == null) {
            return false;
        }
        shadedView = frame;
        try (frame) {
            if (portal.environment.skybox()) {
                RenderSystem.setProjectionMatrix(new Matrix4f(frameProjection), VertexSorting.DISTANCE_TO_ORIGIN);
                portal.environment.renderSky(new Matrix4f(frameProjection), frame);
            }
            if (!drawLods(portal, lodLevel(portal), false, true)) {
                frame.withoutLods();
            }
            RenderSystem.setProjectionMatrix(frame.projection(), VertexSorting.DISTANCE_TO_ORIGIN);
            portal.environment.applyFog();
            boolean reflected = portal.contentCamera.reflected();
            for (RenderType layer : OPAQUE_LAYERS) {
                drawTerrain(portal, layer, reflected);
            }
            frame.features();
            try (PortalLightmapScope lightmap = new PortalLightmapScope(portal.environment.lightmap())) {
                targets.features(0).render(portal.scene, camera, portal.cullFrustum);
                recovered(portal, Failure.FEATURES);
            } catch (RuntimeException failure) {
                LOGGER.debug("Shaded portal {} features failed", portal.key, failure);
                portal.failure = portal.failure == null ? Failure.FEATURES : portal.failure;
            } finally {
                frame.endPhase();
            }
            frame.translucents();
            drawLods(portal, lodLevel(portal), true, true);
            RenderSystem.setProjectionMatrix(frame.projection(), VertexSorting.DISTANCE_TO_ORIGIN);
            portal.environment.applyFog();
            for (RenderType layer : TRANSLUCENT_LAYERS) {
                drawTerrain(portal, layer, reflected);
            }
            portal.environment.renderClouds(frame.projection(), frame);
        } finally {
            shadedView = null;
        }
        drawNestedDestinations(portal, dimensions, clippedProjection);
        RenderSystem.disableScissor();
        return true;
    }

    private static ViewResolution viewResolution() {
        WormholesClient client = WormholesClient.instance();
        return client == null ? ViewResolution.DEFAULT : client.config().viewResolution();
    }

    /**
     * The sections of {@code portal}'s view that open space connects to its opening, or {@code null} to draw every
     * section in the frustum. The walk starts at the sections around the opening, or at the camera for a full-world
     * view, and skips sections wholly on the camera's side of the portal plane, which the plane clips anyway. Moving
     * and scaled views draw everything. Sections not built yet count as open. Kept until the camera changes section or
     * the built sections change.
     */
    private PortalOcclusionWalk.Result reachableSections(Portal portal) {
        if (portal.affine != null || portal.scene.environment().scale() != 1.0F || portal.occluders.isEmpty()) {
            return null;
        }
        BlockPos eye = camera.blockPos();
        long cameraSection = SectionPos.asLong(eye.getX() >> 4, eye.getY() >> 4, eye.getZ() >> 4);
        ApertureDescriptor geometry = portal.scene.geometry();
        if (portal.reachable != null && portal.reachableCamera == cameraSection && portal.reachableEpoch == portal.occlusionEpoch
            && portal.reachableGeometry == geometry) {
            return portal.reachable;
        }
        LongArrayList seeds = new LongArrayList();
        LongPredicate allowed;
        if (portal.fullWorld()) {
            seeds.add(cameraSection);
            allowed = section -> true;
        } else {
            openingSections(geometry, seeds);
            AperturePolygon.Plane plane = portal.contentPlane();
            double side = geometry.frontSide() ? 1.0D : -1.0D;
            // Positive is the camera's side, which the streamed shaders clip; a section reaches at most half its
            // diagonal from its centre.
            allowed = section -> side * plane.signedDistance(new Vec3d((SectionPos.x(section) << 4) + 8.0D, (SectionPos.y(section) << 4) + 8.0D,
                (SectionPos.z(section) << 4) + 8.0D)) < SECTION_HALF_DIAGONAL;
        }
        // Only closed sections can hide anything, so the walk covers them and the seeds; past that every section shows.
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        LongIterator keys = portal.occluders.keySet().iterator();
        LongIterator seedKeys = seeds.iterator();
        while (keys.hasNext() || seedKeys.hasNext()) {
            long key = keys.hasNext() ? keys.nextLong() : seedKeys.nextLong();
            minX = Math.min(minX, SectionPos.x(key));
            minY = Math.min(minY, SectionPos.y(key));
            minZ = Math.min(minZ, SectionPos.z(key));
            maxX = Math.max(maxX, SectionPos.x(key));
            maxY = Math.max(maxY, SectionPos.y(key));
            maxZ = Math.max(maxZ, SectionPos.z(key));
        }
        PortalOcclusionWalk.Bounds bounds = new PortalOcclusionWalk.Bounds(minX - 1, minY - 1, minZ - 1, maxX + 1, maxY + 1, maxZ + 1);
        portal.reachable = PortalOcclusionWalk.visible(seeds, SectionPos.x(cameraSection), SectionPos.y(cameraSection), SectionPos.z(cameraSection),
            bounds, portal.occluders::get, allowed);
        portal.reachableCamera = cameraSection;
        portal.reachableEpoch = portal.occlusionEpoch;
        portal.reachableGeometry = geometry;
        return portal.reachable;
    }

    /** Records a section's face links, counting a change so the next frame walks again. */
    private static void occlude(Portal portal, long key, long visibility) {
        long previous = visibility == PortalOcclusionWalk.OPEN ? portal.occluders.remove(key) : portal.occluders.put(key, visibility);
        if (previous != visibility) {
            portal.occlusionEpoch++;
        }
    }

    /** Adds the sections a block either side of {@code geometry}'s opening rectangle overlaps. */
    private static void openingSections(ApertureDescriptor geometry, LongArrayList seeds) {
        Frame canonical = Frame.canonical(geometry.facingDirection());
        double[] min = {geometry.originX(), geometry.originY(), geometry.originZ()};
        double[] max = min.clone();
        int right = canonical.getRight().axisIndex();
        int up = canonical.getUp().axisIndex();
        int facing = geometry.facingDirection().axisIndex();
        max[right] += geometry.apertureWidth();
        max[up] += geometry.apertureHeight();
        min[facing] = geometry.planeCoordinate() - 1.0D;
        max[facing] = geometry.planeCoordinate() + 1.0D;
        for (int x = Mth.floor(min[0]) >> 4; x <= Mth.floor(max[0]) >> 4; x++) {
            for (int y = Mth.floor(min[1]) >> 4; y <= Mth.floor(max[1]) >> 4; y++) {
                for (int z = Mth.floor(min[2]) >> 4; z <= Mth.floor(max[2]) >> 4; z++) {
                    seeds.add(SectionPos.asLong(x, y, z));
                }
            }
        }
    }

    /** The client level holding the destination: the camera's own, a resident one from seamless travel, or {@code null}. */
    private ClientLevel lodLevel(Portal portal) {
        EnvironmentState.World world = portal.scene.environment().world();
        String dimension = world == null || world.dimensionKey() == null ? null : world.dimensionKey();
        if (dimension == null || dimension.equals(frameLevel.dimension().location().toString())) {
            return frameLevel;
        }
        WormholesClient client = WormholesClient.instance();
        return client == null ? null : client.seamlessTravel().residents().level(dimension);
    }

    /**
     * Draws the destination's Distant Horizons LODs into the view's target, under the streamed sections drawn next.
     * Mirrored, scaled and moving (affine) views show none: DH culls faces by its own winding and knows no content
     * scale. LODs are clipped at the portal plane. When {@code depthMerged}, a shader pack merges LODs and terrain by
     * depth, so coarse LODs that rise above the streamed terrain would cover it; there LODs start beyond the streamed
     * sections' reach, as the main view's start beyond the render distance. Returns whether Distant Horizons drew.
     */
    private boolean drawLods(Portal portal, ClientLevel level, boolean translucent, boolean depthMerged) {
        if (portal.affine != null || portal.scene.environment().scale() != 1.0F) {
            return false;
        }
        // Streamed sections arrive in the source's frame; DH draws the destination level in its own coordinates.
        Matrix4d destinationToRoot = new Matrix4d(portal.contentToRoot)
            .mul(PortalProjection.destinationToSource(portal.scene.environment().transform()));
        if (destinationToRoot.determinant3x3() < 0) {
            return false;
        }
        PortalViewCamera eye = rootCamera.transformed(destinationToRoot, frameProjection);
        // The streamed shaders discard where the camera plane is positive; DH keeps the positive side of its plane.
        Vector4f plane = portal.fullWorld() ? null : PortalLayerMath.viewPlane(new Vector4d(cameraPlane(portal)).negate(),
            new Vec3d(0.0D, 0.0D, 0.0D), camera.viewRotation());
        return DhPortalRendering.drawLods(level, portal.target, eye.pos(), eye.viewRotation(), frameProjection, plane,
            depthMerged ? streamedReach(portal) : 0.0F, translucent);
    }

    /** How far the streamed sections reach horizontally from the view's camera, less one section, in blocks. */
    private float streamedReach(Portal portal) {
        double reach = 0.0D;
        for (LongIterator keys = portal.scene.sectionKeys().iterator(); keys.hasNext();) {
            long key = keys.nextLong();
            double x = (SectionPos.x(key) << 4) + 8.0D - camera.pos().x;
            double z = (SectionPos.z(key) << 4) + 8.0D - camera.pos().z;
            reach = Math.max(reach, x * x + z * z);
        }
        return (float) Math.max(0.0D, Math.sqrt(reach) - 16.0D);
    }

    private void bindDestination(Portal portal) {
        // The viewport is in the pixels of the image the view is composited at, which a scaled target is smaller than.
        PortalViewport viewport = portal.viewport.rescale(portal.imageWidth, portal.imageHeight, portal.target.width, portal.target.height);
        portal.target.bindWrite(true);
        if (viewport == null) {
            RenderSystem.disableScissor();
        } else {
            RenderSystem.enableScissor(viewport.x(), viewport.y(), viewport.width(), viewport.height());
        }
    }

    private static PortalViewport viewport(PortalViewSelection.Window window, int width, int height) {
        int left = Math.clamp((int) Math.floor((window.minX() + 1.0D) * width * 0.5D), 0, width);
        int bottom = Math.clamp((int) Math.floor((window.minY() + 1.0D) * height * 0.5D), 0, height);
        int right = Math.clamp((int) Math.ceil((window.maxX() + 1.0D) * width * 0.5D), 0, width);
        int top = Math.clamp((int) Math.ceil((window.maxY() + 1.0D) * height * 0.5D), 0, height);
        return right > left && top > bottom ? new PortalViewport(left, bottom, right - left, top - bottom) : null;
    }

    private static StreamDemand selectPortal(Portal portal, PortalViewCamera root, Matrix4d toRoot, Matrix4f projection,
                                            PortalViewport parentViewport, RenderDimensions dimensions) {
        portal.updateAffine();
        Matrix4d contentToRoot = contentSpace(portal, toRoot);
        PortalViewCamera camera = root.transformed(toRoot, projection);
        PortalViewCamera contentCamera = contentToRoot.equals(toRoot) ? camera : root.transformed(contentToRoot, projection);
        Vec3d eye = new Vec3d(camera.pos().x, camera.pos().y, camera.pos().z);
        double eyeDistance = portal.sourcePlane().signedDistance(eye);
        if ((portal.geometry.frontSide() ? eyeDistance <= 0.0D : eyeDistance >= 0.0D) || !visiblePortal(portal, eye, camera)) {
            return null;
        }
        Matrix4d viewProjection = new Matrix4d(projection).mul(new Matrix4d(camera.viewRotation()))
            .translate(-camera.pos().x, -camera.pos().y, -camera.pos().z);
        PortalViewport viewport = PortalViewport.coverage(portal.renderAperture(), portal.affine == null ? viewProjection
            : new Matrix4d(viewProjection).mul(portal.affine.meshToSource()), dimensions.width(), dimensions.height());
        if (viewport != null && parentViewport != null) {
            viewport = viewport.intersect(parentViewport);
        }
        return viewport == null ? null : new StreamDemand(camera, contentCamera, contentToRoot, viewport);
    }

    private record StreamDemand(PortalViewCamera camera, PortalViewCamera contentCamera, Matrix4d contentToRoot, PortalViewport viewport) {
    }

    /** Views seen through {@code portal} are drawn at the size of its target, which a shaded view may scale down. */
    private static RenderDimensions childDimensions(Portal portal, RenderDimensions parent) {
        return new RenderDimensions(portal.target.width, portal.target.height, parent.depth() + 1);
    }

    private static PortalViewport childViewport(Portal portal, RenderDimensions dimensions) {
        RenderDimensions child = childDimensions(portal, dimensions);
        return portal.viewport.rescale(dimensions.width(), dimensions.height(), child.width(), child.height());
    }

    private void prepareDestination(Portal portal, RenderDimensions dimensions) {
        // A view seen through another draws at a fraction of the size it is composited at; the composite upscales it.
        ViewResolution resolution = viewResolution();
        int width = resolution.size(dimensions.width(), dimensions.depth(), false);
        int height = resolution.size(dimensions.height(), dimensions.depth(), false);
        portal.target = portal.fullWorld() ? targets.travel(portal.key, width, height)
            : targets.scratch(dimensions.depth(), width, height);
        restoreRetainedMeshes(portal);
        if (!portal.apertureReady) {
            portal.apertureMesh = apertureMesh(portal);
            portal.apertureReady = true;
        }
        if (portal.environment == null) {
            portal.environment = new PortalEnvironmentRenderer();
        }
        portal.environment.prepare(portal.scene.environment(), portal.scene.contentReach(), camera);
        prepareSections(portal, dimensions.width(), dimensions.height(), reachableSections(portal));
    }

    private void prepareSections(Portal portal, int imageWidth, int imageHeight, PortalOcclusionWalk.Result reachable) {
        boolean viewChanged = portal.imageWidth != imageWidth || portal.imageHeight != imageHeight
            || !portal.sortView.matches(camera.pos(), portal.viewport, frameProjection, camera.viewRotation());
        if (viewChanged) {
            portal.imageWidth = imageWidth;
            portal.imageHeight = imageHeight;
            portal.cullFrustum = portal.viewport.frustum(camera, frameProjection, imageWidth, imageHeight);
        }
        if (!viewChanged && !portal.orderDirty && reachable == portal.drawReachable) {
            return;
        }

        // Keep empty sections out of camera updates. Cull against both the opening and the
        // occlusion walk before spending time on distances, sorting or region membership.
        if (portal.orderDirty) {
            portal.drawCandidates.clear();
            for (Section section : portal.sections.values()) {
                if (!section.layers.isEmpty()) {
                    portal.drawCandidates.add(section);
                }
            }
        }
        portal.drawSections.clear();
        for (int index = 0; index < portal.drawRegionCount; index++) {
            portal.drawRegions.get(index).sections.clear();
        }
        portal.drawRegionCount = 0;
        for (Section section : portal.drawCandidates) {
            if ((reachable != null && !reachable.contains(section.key)) || !portal.cullFrustum.isVisible(section.bounds)) {
                continue;
            }
            section.sortDistance = distance(section.key);
            portal.drawSections.add(section);
            for (RenderType layer : TRANSLUCENT_LAYERS) {
                PortalGpuMesh translucent = section.layers.get(layer);
                if (translucent != null) {
                    translucent.sort((float) (camera.pos().x - (SectionPos.x(section.key) << 4)),
                        (float) (camera.pos().y - (SectionPos.y(section.key) << 4)), (float) (camera.pos().z - (SectionPos.z(section.key) << 4)));
                }
            }
        }
        portal.drawSections.sort(FARTHER_SECTION_FIRST);
        // Sections are kept farthest first for translucent blending; opaque layers draw nearest first so the depth
        // test rejects hidden fragments before their fragment program runs.
        for (int index = portal.drawSections.size() - 1; index >= 0; index--) {
            Section section = portal.drawSections.get(index);
            portal.drawRegion(section.region).sections.add(section);
        }
        portal.sortView.set(camera.pos(), portal.viewport, frameProjection, camera.viewRotation());
        portal.drawReachable = reachable;
        portal.orderDirty = false;
    }

    private void clearDestinationSky(Portal portal) {
        PortalEnvironment.Fog fog = portal.environment.fog();
        RenderSystem.clearColor(fog.color().x, fog.color().y, fog.color().z, 1.0F);
        RenderSystem.clearDepth(1.0D);
        RenderSystem.clear(GL11C.GL_COLOR_BUFFER_BIT | GL11C.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
        if (portal.environment.skybox()) {
            RenderSystem.setProjectionMatrix(new Matrix4f(frameProjection), VertexSorting.DISTANCE_TO_ORIGIN);
            portal.environment.renderSky(new Matrix4f(frameProjection), PortalSkyPass.PLAIN);
            RenderSystem.clear(GL11C.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
        }
    }

    private Matrix4f clippedProjection(Portal portal) {
        if (portal.fullWorld()) {
            return new Matrix4f(frameProjection);
        }
        return PortalProjection.clip(frameProjection, camera.viewRotation(), cameraPlane(portal), false);
    }

    private Vector4f cameraPlane(Portal portal) {
        if (portal.fullWorld()) {
            return new Vector4f(0.0f);
        }
        AperturePolygon.Plane plane = portal.contentPlane();
        float side = portal.scene.geometry().frontSide() ? 1 : -1;
        return new Vector4f(side * (float) plane.x(), side * (float) plane.y(), side * (float) plane.z(),
            side * (float) plane.signedDistance(new Vec3d(camera.pos().x, camera.pos().y, camera.pos().z)));
    }

    /**
     * The portals seen through this one, each rendered as its own tree into the next depth's target and composited into
     * this view's target with this view's clipped projection.
     */
    private void drawNestedDestinations(Portal portal, RenderDimensions dimensions, Matrix4f clippedProjection) {
        int previousCeiling = recursionCeiling;
        recursionCeiling = branchCeiling(previousCeiling, dimensions.depth(), portal.scene.geometry().recursionDepth());
        try {
            Matrix4d childSpace = new Matrix4d(portal.contentToRoot)
                .mul(PortalProjection.destinationToSource(portal.scene.environment().transform()));
            for (Portal child : portals.values()) {
                if (child.scene.geometry().parentPortalKey() != portal.key) {
                    continue;
                }
                if (renderTree(child, childSpace, childViewport(portal, dimensions), childDimensions(portal, dimensions))) {
                    bindDestination(portal);
                    composite(child, portal, clippedProjection);
                }
                camera = portal.contentCamera;
            }
        } finally {
            recursionCeiling = previousCeiling;
            camera = portal.contentCamera;
        }
    }

    private static boolean drawsLayer(Portal portal, RenderType layer) {
        for (Section section : portal.drawSections) {
            if (section.layers.containsKey(layer)) {
                return true;
            }
        }
        return false;
    }

    private void drawTerrain(Portal portal, RenderType layer, boolean reflected) {
        if (!drawsLayer(portal, layer)) {
            return;
        }
        boolean translucent = TRANSLUCENT_LAYERS.contains(layer);
        IrisShadedViews.Frame shaded = shadedView;
        ShaderInstance shader = shaded != null ? shaded.terrain(layer)
            : PortalShaders.get(translucent ? PortalShaders.BLOCK_TRANSLUCENT : PortalShaders.BLOCK);
        if (shader == null) {
            if (shaded != null) {
                shaded.endPhase();
            }
            return;
        }
        layer.setupRenderState();
        if (reflected) {
            GL11C.glFrontFace(GL11C.GL_CW);
        }
        try {
            Vector4f plane = cameraPlane(portal);
            if (shaded != null) {
                // Iris programs read their samplers from the shader texture slots rather than the sampler map.
                RenderSystem.setShaderTexture(2, portal.environment.lightmap());
            }
            shader.setSampler("Sampler0", RenderSystem.getShaderTexture(0));
            shader.setSampler("Sampler2", portal.environment.lightmap());
            set(shader.MODEL_VIEW_MATRIX, camera.viewRotation());
            set(shader.PROJECTION_MATRIX, RenderSystem.getProjectionMatrix());
            if (shader.COLOR_MODULATOR != null) {
                shader.COLOR_MODULATOR.set(1.0F, 1.0F, 1.0F, 1.0F);
            }
            if (shader.FOG_START != null) {
                shader.FOG_START.set(RenderSystem.getShaderFogStart());
            }
            if (shader.FOG_END != null) {
                shader.FOG_END.set(RenderSystem.getShaderFogEnd());
            }
            if (shader.FOG_COLOR != null) {
                shader.FOG_COLOR.set(RenderSystem.getShaderFogColor());
            }
            if (shader.FOG_SHAPE != null) {
                shader.FOG_SHAPE.set(RenderSystem.getShaderFogShape().getIndex());
            }
            shader.safeGetUniform("ClipPlane").set(plane.x, plane.y, plane.z, plane.w);
            shader.safeGetUniform("AlphaCutout").set(layer == RenderType.cutoutMipped() ? 0.5F
                : layer == RenderType.cutout() || layer == RenderType.tripwire() ? 0.1F : 0.0F);
            shader.apply();
            if (shaded != null) {
                shaded.clip(shader);
            }
            int draws = shader.CHUNK_OFFSET == null ? 0
                : translucent ? drawSorted(portal, layer, shader.CHUNK_OFFSET) : drawBatched(portal, layer, shader.CHUNK_OFFSET);
            if (draws > 0) {
                terrainDraws += draws;
                frameTerrainDraws += draws;
                portal.lastDrawFrame = preparedFrame;
            }
            PortalGpuMesh.unbind();
            shader.clear();
        } finally {
            if (reflected) {
                GL11C.glFrontFace(GL11C.GL_CCW);
            }
            layer.clearRenderState();
            if (shaded != null) {
                shaded.endPhase();
            }
        }
    }

    /** Draws a translucent layer section by section, farthest first, each from its own origin. Returns the sections drawn. */
    private int drawSorted(Portal portal, RenderType layer, Uniform chunkOffset) {
        int draws = 0;
        for (Section section : portal.drawSections) {
            PortalGpuMesh mesh = section.layers.get(layer);
            if (mesh == null) {
                continue;
            }
            chunkOffset.set((float) ((SectionPos.x(section.key) << 4) - camera.pos().x),
                (float) ((SectionPos.y(section.key) << 4) - camera.pos().y), (float) ((SectionPos.z(section.key) << 4) - camera.pos().z));
            chunkOffset.upload();
            if (mesh.drawBound()) {
                draws++;
            }
        }
        return draws;
    }

    /** Draws an opaque layer a region at a time: its sections share the region's origin and one draw call. Returns the sections drawn. */
    private int drawBatched(Portal portal, RenderType layer, Uniform chunkOffset) {
        if (terrainBatch == null) {
            terrainBatch = new PortalMeshPool.Batch();
        }
        int draws = 0;
        for (int index = 0; index < portal.drawRegionCount; index++) {
            DrawRegion region = portal.drawRegions.get(index);
            boolean started = false;
            for (Section section : region.sections) {
                PortalGpuMesh mesh = section.layers.get(layer);
                if (mesh == null) {
                    continue;
                }
                if (!started) {
                    chunkOffset.set((float) (region.x - camera.pos().x), (float) (region.y - camera.pos().y), (float) (region.z - camera.pos().z));
                    chunkOffset.upload();
                    started = true;
                }
                if (mesh.collect(terrainBatch)) {
                    draws++;
                }
            }
            terrainBatch.draw();
        }
        return draws;
    }

    private static void set(Uniform uniform, Matrix4f value) {
        if (uniform != null) {
            uniform.set(value);
        }
    }

    private static PortalGpuMesh fullscreenMesh() {
        ByteBuffer vertices = MemoryUtil.memAlloc(4 * 12);
        try {
            vertices.putFloat(-1).putFloat(-1).putFloat(0);
            vertices.putFloat(1).putFloat(-1).putFloat(0);
            vertices.putFloat(1).putFloat(1).putFloat(0);
            vertices.putFloat(-1).putFloat(1).putFloat(0);
            vertices.flip();
            return PortalGpuMesh.quads(vertices, DefaultVertexFormat.POSITION, 4, null);
        } finally {
            MemoryUtil.memFree(vertices);
        }
    }

    private void releaseFrameTargets() {
        targets.close();
        portalLayer = null;
        if (layerMesh != null) {
            layerMesh.close();
            layerMesh = null;
        }
        if (terrainBatch != null) {
            terrainBatch.close();
            terrainBatch = null;
        }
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
        return new Matrix4f(camera.viewRotation()).translate((float) -camera.pos().x, (float) -camera.pos().y, (float) -camera.pos().z)
            .mul(new Matrix4f(portal.affine.meshToSource()));
    }

    private Matrix4f apertureTransform(ApertureDescriptor geometry) {
        return new Matrix4f(camera.viewRotation()).translate((float) (geometry.originX() - camera.pos().x),
            (float) (geometry.originY() - camera.pos().y), (float) (geometry.originZ() - camera.pos().z));
    }

    private double distance(long key) {
        double x = (SectionPos.x(key) << 4) + 8.0 - camera.pos().x;
        double y = (SectionPos.y(key) << 4) + 8.0 - camera.pos().y;
        double z = (SectionPos.z(key) << 4) + 8.0 - camera.pos().z;
        return x * x + y * y + z * z;
    }

    private static boolean visiblePortal(Portal portal, Vec3d eye, PortalViewCamera camera) {
        return camera.frustum() == null || Math.abs(portal.sourcePlane().signedDistance(eye)) < 0.2
            || camera.frustum().isVisible(portal.bounds);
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
        portal.occluders.clear();
        portal.occlusionEpoch++;
        portal.reconcile = true;
        portal.drawCandidates.clear();
        portal.drawReachable = null;
        portal.drawSections.clear();
        portal.drawRegions.clear();
        portal.drawRegionCount = 0;
        portal.orderDirty = true;
        releaseTarget(portal);
        if (portal.environment != null) {
            portal.environment.close();
            portal.environment = null;
        }
        closeAperture(portal);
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
            portal.reconcile = true;
        }
    }

    private static void recovered(Portal portal, Failure kind) {
        if (portal.active && portal.failure == kind) {
            portal.failure = null;
        }
    }

    private static void releaseTarget(Portal portal) {
        portal.target = null;
        portal.parentClip = null;
    }

    private boolean retainMesh(Portal portal, Section section) {
        if (section.identity == null || portal.failure != null || portal.dirty.contains(section.key)
            || portal.building.contains(section.key) || section.revision != portal.scene.revision(section.key)) {
            return false;
        }
        RetainedMeshKey key = new RetainedMeshKey(section.identity, section.key);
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
        while (!retainedMeshes.isEmpty() && retainedProofBytes > 32L * 1024 * 1024) {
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
        removeRetainedMesh(new RetainedMeshKey(cached.identity, sectionKey));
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
        return context.sameContext(key.identity) && !portal.sections.containsKey(key.section) && !portal.building.contains(key.section)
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
        occlude(portal, cached.key, cached.visibility);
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

    private record RetainedMeshKey(PortalScene.MeshIdentity identity, long section) {
        @Override
        public int hashCode() {
            return 31 * identity.contextHash() + Long.hashCode(section);
        }

        @Override
        public boolean equals(Object value) {
            return this == value || value instanceof RetainedMeshKey other && section == other.section
                && identity.sameContext(other.identity);
        }
    }

    /** Drops a section's meshes; they close once no draw list of this frame can still hold them. */
    private void closeSection(Section section) {
        for (PortalGpuMesh mesh : section.layers.values()) {
            gpuBytes -= mesh.bytes();
            retiredMeshes.retire(mesh, preparedFrame);
        }
    }

    private record MeshCompletion(Portal portal, long key, long revision, int generation, PortalScene.MeshIdentity identity,
                                  PortalSectionMesh mesh, Throwable failure) {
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
        private final Matrix4d toRoot = new Matrix4d();
        private final Matrix4d contentToRoot = new Matrix4d();
        private final List<Section> drawSections = new ArrayList<>();
        /** The first {@code drawRegionCount} entries hold this frame's visible sections by region, nearest first. */
        private final List<DrawRegion> drawRegions = new ArrayList<>();
        private int drawRegionCount;
        private final List<Section> drawCandidates = new ArrayList<>();
        private final PortalSortView sortView = new PortalSortView();
        private PortalOcclusionWalk.Result drawReachable;
        private boolean orderDirty = true;
        /**
         * The face links of every section whose blocks close any of them, kept while its mesh is released since they
         * describe the blocks rather than the mesh. Sections missing here are open.
         */
        private final Long2LongOpenHashMap occluders = new Long2LongOpenHashMap();
        /** Counts changes to {@link #occluders}, which invalidate {@link #reachable}. */
        private long occlusionEpoch;
        /** The occlusion walk's result for the camera section and epoch below, or null before the first walk. */
        private PortalOcclusionWalk.Result reachable;
        private long reachableCamera;
        private long reachableEpoch = -1L;
        private ApertureDescriptor reachableGeometry;

        {
            occluders.defaultReturnValue(PortalOcclusionWalk.OPEN);
        }
        private PortalViewCamera camera;
        private PortalViewCamera contentCamera;
        private Frustum cullFrustum;
        private boolean rendered;
        private long lastDrawFrame = -1L;
        private long lastCompositeFrame = -1L;
        private boolean rendering;
        private Vector4f parentClip;
        private ApertureDescriptor parentClipGeometry;
        private ViewStreamMessage.PortalAffine parentClipAffine;
        private final Matrix4d parentClipToRoot = new Matrix4d();
        private PortalViewport viewport;
        private AperturePolygon aperture;
        private AffinePortalSurface affine;
        private AABB bounds;
        private final Long2ObjectOpenHashMap<Section> sections = new Long2ObjectOpenHashMap<>();
        private final LongLinkedOpenHashSet dirty = new LongLinkedOpenHashSet();
        /** Dirty sections that had a mesh when marked, changed ones first; a section released since moves to {@link #firstBuilds} when met. */
        private final LongLinkedOpenHashSet rebuilds = new LongLinkedOpenHashSet();
        /** Dirty sections that had no mesh when marked, walked nearest first; a section built since moves to {@link #rebuilds} when met. */
        private final SectionColumns firstBuilds = new SectionColumns();
        /** Dirty sections that were empty or had a reusable mesh when marked: installed without a compile slot. */
        private final LongLinkedOpenHashSet cheap = new LongLinkedOpenHashSet();
        /** Resident sections holding mesh bytes, walked farthest first when the view camera moves. */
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
        /**
         * Whether the view was rebuilt from nothing since {@code dirty} was last reconciled with the scene, which was
         * {@code reconciledScene} at content revision {@code reconciledContent}.
         */
        private boolean reconcile = true;
        private PortalScene reconciledScene;
        private long reconciledContent;
        private long cameraSection = Long.MIN_VALUE;
        private long restoreSequence;
        private boolean active = true;
        private Failure failure;
        private long contentFailureSection;
        private long retryAt;
        private int generation;
        private TextureTarget target;
        /** The size the target's image spans where it is composited; larger than the target when it is scaled down. */
        private int imageWidth;
        private int imageHeight;
        private PortalEnvironmentRenderer environment;
        private PortalGpuMesh apertureMesh;
        private boolean apertureReady;
        private PortalOpening.Frame opening = PortalOpening.Frame.OPEN;
        private ShapeMesh apertureShape;
        private int apertureSubdivisions;
        private float apertureFeather;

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

        /** This frame's draw list for {@code region}, added after the regions already in use when it has none yet. */
        private DrawRegion drawRegion(long region) {
            for (int index = 0; index < drawRegionCount; index++) {
                if (drawRegions.get(index).key == region) {
                    return drawRegions.get(index);
                }
            }
            if (drawRegionCount == drawRegions.size()) {
                drawRegions.add(new DrawRegion());
            }
            DrawRegion added = drawRegions.get(drawRegionCount++);
            added.locate(region);
            return added;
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
            parentClip = null;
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
            geometry = scene.geometry();
            aperture = AperturePolygon.from(geometry);
            Vec3d min = aperture.point(0, 0);
            Vec3d max = aperture.point(scene.geometry().apertureWidth(), scene.geometry().apertureHeight());
            bounds = new AABB(min.x(), min.y(), min.z(), max.x(), max.y(), max.z()).inflate(0.01);
        }
    }

    /** The visible sections of one {@link PortalMeshRegions region}, whose opaque meshes share its origin. */
    private static final class DrawRegion {
        private long key;
        private int x;
        private int y;
        private int z;
        private final List<Section> sections = new ArrayList<>();

        private void locate(long region) {
            key = region;
            x = PortalMeshRegions.originBlock(SectionPos.x(region));
            y = PortalMeshRegions.originBlock(SectionPos.y(region));
            z = PortalMeshRegions.originBlock(SectionPos.z(region));
        }
    }

    private static final class Section {
        private final long key;
        /** The section's region, packed as a section position. */
        private final long region;
        private long revision;
        private PortalScene.MeshIdentity identity;
        private long retainedSequence;
        private double sortDistance;
        private final AABB bounds;
        private final Map<RenderType, PortalGpuMesh> layers = new IdentityHashMap<>();
        /** Which faces the section's open space links; see {@link PortalOcclusionWalk}. */
        private long visibility = PortalOcclusionWalk.OPEN;

        private Section(long key, long revision) {
            this.key = key;
            this.revision = revision;
            region = SectionPos.asLong(PortalMeshRegions.region(SectionPos.x(key)), PortalMeshRegions.region(SectionPos.y(key)),
                PortalMeshRegions.region(SectionPos.z(key)));
            int x = SectionPos.x(key) << 4;
            int y = SectionPos.y(key) << 4;
            int z = SectionPos.z(key) << 4;
            bounds = new AABB(x - 1, y - 1, z - 1, x + 17, y + 17, z + 17);
        }
    }
}
