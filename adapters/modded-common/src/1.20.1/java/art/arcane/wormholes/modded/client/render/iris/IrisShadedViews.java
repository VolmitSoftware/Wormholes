package art.arcane.wormholes.modded.client.render.iris;

import art.arcane.wormholes.modded.client.render.PortalSkyPass;
import art.arcane.wormholes.modded.client.render.dh.DhPortalRendering;
import art.arcane.wormholes.modded.client.render.stencil.ClipShaderTransformation;
import art.arcane.wormholes.modded.client.render.stencil.PortalClipShaders;
import art.arcane.wormholes.modded.client.render.stencil.PortalClipState;
import art.arcane.wormholes.modded.client.render.stencil.PortalStencil;
import art.arcane.wormholes.modded.mixin.client.ClientWorldMinecraftAccess;
import art.arcane.wormholes.modded.mixin.client.IrisPortalFinalPassAccess;
import art.arcane.wormholes.modded.mixin.client.IrisPortalPipelineAccess;
import art.arcane.wormholes.modded.mixin.client.IrisPortalRenderingAccess;
import art.arcane.wormholes.modded.mixin.client.IrisPortalTargetsAccess;
import com.google.common.collect.ImmutableList;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.logging.LogUtils;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.compat.dh.DHCompat;
import net.irisshaders.iris.compat.dh.DHCompatInternal;
import net.irisshaders.iris.gl.IrisRenderSystem;
import net.irisshaders.iris.gl.program.ProgramSamplers;
import net.irisshaders.iris.gl.program.ProgramUniforms;
import net.irisshaders.iris.gl.texture.DepthBufferFormat;
import net.irisshaders.iris.gl.texture.DepthCopyStrategy;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.pipeline.WorldRenderingPhase;
import net.irisshaders.iris.pipeline.WorldRenderingPipeline;
import net.irisshaders.iris.pipeline.programs.ShaderKey;
import net.irisshaders.iris.shaderpack.ShaderPack;
import net.irisshaders.iris.shaderpack.materialmap.NamespacedId;
import net.irisshaders.iris.shaderpack.materialmap.WorldRenderingSettings;
import net.irisshaders.iris.shadows.ShadowRenderTargets;
import net.irisshaders.iris.targets.DepthTexture;
import net.irisshaders.iris.targets.RenderTargets;
import net.irisshaders.iris.uniforms.CapturedRenderingState;
import net.irisshaders.iris.vertices.ImmediateState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.biome.Biome;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3d;
import org.joml.Vector4fc;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.slf4j.Logger;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Shades streamed portal views with the active Iris or Oculus shader pack on 1.20.1. Iris 1.7 keeps one pipeline per
 * dimension and cannot re-enter it mid-frame, so every view gets a pipeline of its own, built from the pack's program
 * set for the destination dimension. After the main pipeline's final pass, a view runs a whole frame on its pipeline
 * (clear, prepare passes, gbuffers, deferred, composite and final) with Minecraft's main target pointed at the view's
 * target, so the final pass writes the shaded destination image where the streamed composite expects it.
 *
 * <p>Building a pipeline compiles the whole pack and stalls the render thread for up to seconds, so a pipeline outlives
 * its view: a closed or replaced view parks it, and the next view into the same dimension takes it over. Crossing to a
 * two-sided portal's other side replaces the view's scene, and leaving and re-entering a portal's range opens a new
 * view; neither builds again.
 *
 * <p>The view's shadow maps are never drawn, which would need a shadow pass over the destination world; they are
 * cleared to the far plane, so views are evenly lit by the sun, dimmed only where the pack applies sky light. Render
 * thread only.
 */
public final class IrisShadedViews {
    private static final Logger LOGGER = LogUtils.getLogger();
    /** Pipelines held at once, in use and parked; each holds a full set of the pack's render targets. */
    private static final int MAX_PIPELINES = 4;
    /** A pipeline unused for this long may be replaced; one in use is never evicted to make room for another view. */
    private static final long IDLE_NANOS = 2_000_000_000L;
    /** A parked pipeline no view has taken over for this long is released. */
    private static final long PARKED_NANOS = 300_000_000_000L;

    private static final Map<Integer, View> VIEWS = new LinkedHashMap<>(8, 0.75F, true);
    /** Pipelines of closed views, oldest first. */
    private static final List<View> PARKED = new ArrayList<>();
    private static final Set<Integer> FAILED = new HashSet<>();
    private static final Set<IrisRenderingPipeline> REPORTED = Collections.newSetFromMap(new WeakHashMap<>());
    private static ShaderPack owner;
    private static boolean rendering;
    private static Holder<Biome> biome;
    /** A far-plane Distant Horizons depth for views that draw no LODs, and the framebuffer that clears DH depths. */
    private static DepthTexture emptyLodDepth;
    private static int lodDepthFramebuffer;

    private IrisShadedViews() {
    }

    /**
     * Whether a shader pack is active and its main pipeline is an Iris pipeline that views can be built from. A pack
     * reload replaces the pack, which releases the view pipelines built from the previous one.
     */
    public static boolean available() {
        ShaderPack pack = Iris.getCurrentPack().orElse(null);
        if (!(Iris.getPipelineManager().getPipelineNullable() instanceof IrisRenderingPipeline) || pack == null) {
            return false;
        }
        if (pack != owner) {
            clear();
            owner = pack;
        }
        expire(System.nanoTime());
        return true;
    }

    /** Whether a view frame is running; the pipeline's own final pass must not composite streamed views again. */
    public static boolean rendering() {
        return rendering;
    }

    /** The destination biome the running view frame's biome uniforms read, or {@code null} outside one. */
    public static Holder<Biome> biome() {
        return rendering ? biome : null;
    }

    /**
     * Opens a shaded frame for {@code key} into {@code target}, or returns {@code null} when the view cannot be shaded
     * (no pack, or its pipeline failed to build) and must be drawn unshaded. {@code level} is the destination's client
     * level when the client holds one, or {@code null} to keep the camera's. {@code biomeKey} is the biome at the
     * destination eye, or {@code null} to keep the player's.
     */
    public static Frame open(int key, String dimension, ClientLevel level, String biomeKey, RenderTarget target, Matrix4fc view, Matrix4fc projection,
                             Matrix4fc obliqueProjection, Vector4fc clipPlane, float fogRed, float fogGreen, float fogBlue, float partialTicks) {
        if (rendering || !available() || FAILED.contains(key)) {
            return null;
        }
        View entry = VIEWS.get(key);
        if (entry != null && !entry.dimension.equals(dimension)) {
            park(VIEWS.remove(key));
            entry = null;
        }
        if (entry == null) {
            entry = adopt(key, dimension);
        }
        if (entry == null && !room()) {
            return null;
        }
        Frame frame = new Frame(target, level, biomeKey);
        try {
            // The pipeline is built and run against the view's target as Minecraft's main target, so its depth
            // attachments, final pass and buffer sizes all follow the view's target rather than the screen's.
            frame.swap();
            if (entry == null) {
                entry = create(key, dimension, level != null);
                if (entry == null) {
                    frame.restore();
                    return null;
                }
            }
            entry.used = System.nanoTime();
            frame.begin(entry, view, projection, obliqueProjection, clipPlane, fogRed, fogGreen, fogBlue, partialTicks);
        } catch (RuntimeException | Error failure) {
            try {
                frame.restore();
            } catch (RuntimeException | Error cleanup) {
                failure.addSuppressed(cleanup);
            }
            View failed = VIEWS.remove(key);
            if (failed != null) {
                failed.pipeline.destroy();
            }
            FAILED.add(key);
            LOGGER.error("Unable to shade portal view {} into {}; it is drawn unshaded", key, dimension, failure);
            return null;
        }
        return frame;
    }

    /** Parks the pipeline of a view that closed or whose scene was replaced, for the next view into its dimension. */
    public static void forget(int key) {
        View entry = VIEWS.remove(key);
        FAILED.remove(key);
        if (entry != null) {
            park(entry);
        }
    }

    /** Releases every view pipeline, after a pack reload or when the streamed renderer resets. */
    public static void clear() {
        List<View> entries = new ArrayList<>(VIEWS.values());
        entries.addAll(PARKED);
        VIEWS.clear();
        PARKED.clear();
        FAILED.clear();
        owner = null;
        for (View entry : entries) {
            try {
                entry.pipeline.destroy();
            } catch (RuntimeException failure) {
                LOGGER.warn("Unable to release a portal view pipeline", failure);
            }
        }
    }

    private static View create(int key, String dimension, boolean destinationLevel) {
        ShaderPack pack = Iris.getCurrentPack().orElse(null);
        if (pack == null) {
            return null;
        }
        SettingsSnapshot settings = SettingsSnapshot.capture();
        try {
            IrisRenderingPipeline pipeline = new IrisRenderingPipeline(pack.getProgramSet(new NamespacedId(dimension)));
            View entry = new View(dimension, pipeline);
            VIEWS.put(key, entry);
            LOGGER.info("Portal view {} into {} is shaded by its own shader pipeline, lit by {} level", key, dimension,
                destinationLevel ? "the destination's" : "the camera's");
            return entry;
        } catch (RuntimeException | Error failure) {
            FAILED.add(key);
            LOGGER.error("Unable to build a shader pipeline for portal view {} into {}; it is drawn unshaded", key, dimension, failure);
            return null;
        } finally {
            settings.restore();
        }
    }

    private static void park(View entry) {
        entry.used = System.nanoTime();
        PARKED.add(entry);
    }

    /** Hands the most recently parked pipeline of {@code dimension} to view {@code key}. */
    private static View adopt(int key, String dimension) {
        for (int index = PARKED.size() - 1; index >= 0; index--) {
            View entry = PARKED.get(index);
            if (entry.dimension.equals(dimension)) {
                PARKED.remove(index);
                VIEWS.put(key, entry);
                return entry;
            }
        }
        return null;
    }

    private static void expire(long now) {
        while (!PARKED.isEmpty() && now - PARKED.get(0).used >= PARKED_NANOS) {
            PARKED.remove(0).pipeline.destroy();
        }
    }

    /**
     * Whether another pipeline fits, releasing the oldest parked one, or else the least recently used idle one, when
     * the cache is full.
     */
    private static boolean room() {
        if (VIEWS.size() + PARKED.size() < MAX_PIPELINES) {
            return true;
        }
        if (!PARKED.isEmpty()) {
            PARKED.remove(0).pipeline.destroy();
            return true;
        }
        Iterator<Map.Entry<Integer, View>> eldest = VIEWS.entrySet().iterator();
        View evicted = eldest.next().getValue();
        if (System.nanoTime() - evicted.used < IDLE_NANOS) {
            return false;
        }
        eldest.remove();
        evicted.pipeline.destroy();
        return true;
    }

    private static final class View {
        private final String dimension;
        private final IrisRenderingPipeline pipeline;
        private long used;
        /** The target the pipeline last drew into. */
        private RenderTarget target;
        /** Whether shadowtex1 holds the cleared shadowtex0; nothing else writes it while the view owns the pipeline. */
        private boolean shadowsCleared;
        /** Whether the pipeline's terrain programs carry the portal clip plane; their programs never change. */
        private final boolean clipPatched;
        /**
         * The copy that fills the pipeline's depthtex1 and depthtex2 where glCopyImageSubData is missing (macOS), or
         * {@code null} to keep Iris's. Iris falls back to glCopyTexSubImage2D there, or to a blit of the depth and
         * stencil bits; at 1080p a blit of the depth bit alone takes a quarter of the render thread time of either, and
         * less GPU time.
         */
        private final DepthCopyStrategy depthBlit = GL.getCapabilities().glCopyImageSubData == 0L ? new IrisDepthBlit() : null;

        private View(String dimension, IrisRenderingPipeline pipeline) {
            this.dimension = dimension;
            this.pipeline = pipeline;
            clipPatched = clipPatched(pipeline);
        }
    }

    private static boolean clipPatched(IrisRenderingPipeline pipeline) {
        for (ShaderKey key : new ShaderKey[] {ShaderKey.TERRAIN_SOLID, ShaderKey.TERRAIN_CUTOUT, ShaderKey.TERRAIN_TRANSLUCENT}) {
            ShaderInstance shader = pipeline.getShaderMap().getShader(key);
            if (shader == null || GL20C.glGetUniformLocation(shader.getId(), ClipShaderTransformation.CLIP_PLANE) < 0) {
                return false;
            }
        }
        return true;
    }

    /**
     * Turns depth writes on in GL and in the game's cached state. The pack's passes can leave GL's depth mask off while
     * the cache says on, and a cached {@code depthMask(true)} is then skipped.
     */
    public static void forceDepthWrites() {
        GlStateManager._depthMask(false);
        GlStateManager._depthMask(true);
    }

    /**
     * One shaded view frame. Draw the sky through this frame's sky pass, then opaque terrain and features, call
     * {@link #translucents()}, draw translucent terrain and clouds, then close.
     */
    public static final class Frame implements AutoCloseable, PortalSkyPass {
        private IrisRenderingPipeline pipeline;
        private final RenderTarget target;
        private final ClientLevel level;
        private final Holder<Biome> destinationBiome;
        private final Minecraft minecraft = Minecraft.getInstance();
        private final ClientLevel camera;
        private final RenderTarget main;
        private final WorldRenderingPipeline selected;
        private final Matrix4f modelView;
        private final Matrix4f projection;
        private final Vector3d fogColor;
        private final float tickDelta;
        private final boolean renderingLevel;
        private final boolean extendedFormat;
        private final Vector4fc previousPlane = PortalClipState.current();
        private final boolean previousClipping = PortalStencil.clipping();
        private Matrix4f viewProjection;
        private boolean swapped;
        private boolean begun;
        private boolean closed;

        private Frame(RenderTarget target, ClientLevel level, String biomeKey) {
            this.target = target;
            this.level = level;
            camera = minecraft.level;
            ResourceLocation biomeId = biomeKey == null ? null : ResourceLocation.tryParse(biomeKey);
            destinationBiome = biomeId == null || camera == null ? null : camera.registryAccess().registryOrThrow(Registries.BIOME)
                .getHolder(ResourceKey.create(Registries.BIOME, biomeId)).orElse(null);
            main = minecraft.getMainRenderTarget();
            selected = ((IrisPortalPipelineAccess) Iris.getPipelineManager()).wormholes$pipeline();
            CapturedRenderingState state = CapturedRenderingState.INSTANCE;
            modelView = state.getGbufferModelView() == null ? null : new Matrix4f(state.getGbufferModelView());
            projection = state.getGbufferProjection() == null ? null : new Matrix4f(state.getGbufferProjection());
            fogColor = state.getFogColor() == null ? null : new Vector3d(state.getFogColor());
            tickDelta = state.getTickDelta();
            renderingLevel = ImmediateState.isRenderingLevel;
            extendedFormat = ImmediateState.renderWithExtendedVertexFormat;
        }

        private void swap() {
            rendering = true;
            biome = destinationBiome;
            ((ClientWorldMinecraftAccess) minecraft).wormholes$mainRenderTarget(target);
            swapped = true;
            if (level != null) {
                // The pack's uniforms (time of day, sky and fog colours, weather, dimension effects) read the client
                // level; the destination's own level makes the view lit as it is when standing in it.
                minecraft.level = level;
            }
        }

        private void begin(View entry, Matrix4fc view, Matrix4fc projection, Matrix4fc obliqueProjection, Vector4fc clipPlane,
                           float fogRed, float fogGreen, float fogBlue, float partialTicks) {
            pipeline = entry.pipeline;
            // The pack reconstructs distances from depth assuming an ordinary projection, so an oblique near plane
            // reads as distant fog. The portal plane clips through gl_ClipDistance when the terrain programs carry
            // the clip patch, and only falls back to the oblique projection when they do not.
            boolean planeClip = clipPlane != null && entry.clipPatched;
            if (clipPlane != null && !planeClip && REPORTED.add(pipeline)) {
                LOGGER.warn("The shader pack's terrain programs carry no portal clip plane; portal views clip by an oblique projection,"
                    + " which can fog them");
            }
            viewProjection = new Matrix4f(planeClip || clipPlane == null ? projection : obliqueProjection);
            PortalClipState.set(planeClip ? clipPlane : null);
            PortalStencil.clipping(planeClip);
            ((IrisPortalPipelineAccess) Iris.getPipelineManager()).wormholes$pipeline(pipeline);
            RenderTargets targets = ((IrisPortalRenderingAccess) pipeline).wormholes$renderTargets();
            boolean retargeted = entry.target != target || targets.getDepthTexture() != target.getDepthTextureId();
            if (retargeted) {
                // Iris rebinds its depth attachments, and its final pass its colour attachment, only when the main
                // target's buffer versions or texture ids change. The versions count per target, and a recreated
                // target can get the freed texture names back, so another target can match both and the pipeline
                // would keep drawing into the textures of a target that no longer exists.
                ((IrisPortalTargetsAccess) targets).wormholes$depthBufferVersion(Integer.MIN_VALUE);
                ((IrisPortalFinalPassAccess) ((IrisPortalRenderingAccess) pipeline).wormholes$finalPassRenderer())
                    .wormholes$colorTextureVersion(Integer.MIN_VALUE);
            }
            entry.target = target;
            CapturedRenderingState state = CapturedRenderingState.INSTANCE;
            state.setGbufferModelView(new Matrix4f(view));
            state.setGbufferProjection(new Matrix4f(viewProjection));
            state.setFogColor(fogRed, fogGreen, fogBlue);
            state.setTickDelta(partialTicks);
            ImmediateState.isRenderingLevel = true;
            ImmediateState.renderWithExtendedVertexFormat = true;
            RenderSystem.disableScissor();
            // LevelRenderer.renderLevel clears the main target's depth before Iris begins a frame; a view does it here.
            target.bindWrite(true);
            forceDepthWrites();
            RenderSystem.clearColor(fogRed, fogGreen, fogBlue, 0.0F);
            RenderSystem.clearDepth(1.0D);
            RenderSystem.clear(GL11C.GL_COLOR_BUFFER_BIT | GL11C.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
            begun = true;
            pipeline.beginLevelRendering();
            if (entry.depthBlit != null) {
                // Iris picks its own depth copy again when the depth format changes.
                ((IrisPortalTargetsAccess) targets).wormholes$copyStrategy(entry.depthBlit);
            }
            // Iris clears the shadow colour buffers every frame, in full when they are new and by these passes after.
            // A view draws no shadow pass, so they stay as the full clear left them.
            ((IrisPortalRenderingAccess) pipeline).wormholes$shadowClearPasses(ImmutableList.of());
            if (retargeted) {
                DhPortalRendering.reattachPackDepth(pipeline.getDHCompat().getInstance());
            }
            if (!entry.shadowsCleared) {
                // Iris clears shadowtex0 each frame with the current clear depth, 1 here, but only the shadow pass
                // writes shadowtex1 and the view runs none, so it would keep whatever the driver allocated it with.
                ShadowRenderTargets shadows = ((IrisPortalRenderingAccess) pipeline).wormholes$shadowRenderTargets();
                if (shadows != null) {
                    shadows.copyPreTranslucentDepth();
                }
                entry.shadowsCleared = true;
            }
            pipeline.setPhase(WorldRenderingPhase.NONE);
            ((IrisPortalRenderingAccess) pipeline).wormholes$prepareRenderer().renderAll();
            target.bindWrite(true);
        }

        /** The projection the view's geometry is drawn with. */
        public Matrix4f projection() {
            return new Matrix4f(viewProjection);
        }

        /** Uploads the portal clip plane into a pack program just applied; Iris's apply skips the game's upload hook. */
        public void clip(ShaderInstance shader) {
            PortalClipShaders.apply(shader);
        }

        /** The pack's terrain program for a chunk layer, or {@code null} when the pack has none. */
        public ShaderInstance terrain(RenderType layer) {
            boolean translucent = layer == RenderType.translucent() || layer == RenderType.tripwire();
            pipeline.setPhase(translucent ? WorldRenderingPhase.TERRAIN_TRANSLUCENT
                : layer == RenderType.solid() ? WorldRenderingPhase.TERRAIN_SOLID
                : layer == RenderType.cutoutMipped() ? WorldRenderingPhase.TERRAIN_CUTOUT_MIPPED : WorldRenderingPhase.TERRAIN_CUTOUT);
            return pipeline.getShaderMap().getShader(translucent ? ShaderKey.TERRAIN_TRANSLUCENT
                : layer == RenderType.solid() ? ShaderKey.TERRAIN_SOLID : ShaderKey.TERRAIN_CUTOUT);
        }

        /** Selects the pack's sky and cloud programs: the game's shader getters return them while a sky stage is active. */
        @Override
        public void stage(Stage stage) {
            pipeline.setPhase(switch (stage) {
                case CUSTOM_SKY -> WorldRenderingPhase.CUSTOM_SKY;
                case SKY -> WorldRenderingPhase.SKY;
                case SUNSET -> WorldRenderingPhase.SUNSET;
                case SUN -> WorldRenderingPhase.SUN;
                case MOON -> WorldRenderingPhase.MOON;
                case STARS -> WorldRenderingPhase.STARS;
                case VOID -> WorldRenderingPhase.VOID;
                case CLOUDS -> WorldRenderingPhase.CLOUDS;
                case NONE -> WorldRenderingPhase.NONE;
            });
        }

        @Override
        public float sunPathRotation() {
            return pipeline.getSunPathRotation();
        }

        @Override
        public boolean sun() {
            return pipeline.shouldRenderSun();
        }

        @Override
        public boolean moon() {
            return pipeline.shouldRenderMoon();
        }

        /** Selects the pack's entity programs for the entities and block entities drawn next. */
        public void features() {
            pipeline.setPhase(WorldRenderingPhase.ENTITIES);
        }

        public void endPhase() {
            pipeline.setPhase(WorldRenderingPhase.NONE);
        }

        /**
         * Shows the pack no Distant Horizons LODs, for a view that draws none (mirrored, scaled or moving views, or no
         * destination level). The pack reads LOD depth from DH's own depth texture, which holds whatever DH drew last,
         * the main view's LODs among it, or from no texture at all when this pipeline never drew LODs; either way it
         * lights and fogs phantom LOD terrain across the view, which washes it out to the fog colour. Both of the
         * pipeline's DH depth textures read as the far plane instead. DH points the pipeline back at its own texture
         * before it next draws into it.
         */
        public void withoutLods() {
            DHCompat compat = pipeline.getDHCompat();
            if (compat == null || !(compat.getInstance() instanceof DHCompatInternal internal)) {
                return;
            }
            if (emptyLodDepth == null) {
                emptyLodDepth = new DepthTexture("Wormholes empty LOD depth", 1, 1, DepthBufferFormat.DEPTH32F);
                clearDepth(emptyLodDepth.getTextureId());
            }
            internal.reconnectDHTextures(emptyLodDepth.getTextureId());
            clearDepth(internal.getDepthTexNoTranslucent());
            target.bindWrite(true);
        }

        private static void clearDepth(int texture) {
            if (texture <= 0) {
                return;
            }
            if (lodDepthFramebuffer == 0) {
                lodDepthFramebuffer = GlStateManager.glGenFramebuffers();
            }
            GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, lodDepthFramebuffer);
            GlStateManager._glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_DEPTH_ATTACHMENT, GL11C.GL_TEXTURE_2D, texture, 0);
            GL11C.glDrawBuffer(GL11C.GL_NONE);
            GL11C.glReadBuffer(GL11C.GL_NONE);
            forceDepthWrites();
            RenderSystem.clearDepth(1.0D);
            GlStateManager._clear(GL11C.GL_DEPTH_BUFFER_BIT, false);
            GlStateManager._glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_DEPTH_ATTACHMENT, GL11C.GL_TEXTURE_2D, 0, 0);
        }

        /** Runs the pack's deferred passes; translucent geometry drawn after this is lit over the deferred image. */
        public void translucents() {
            pipeline.beginHand();
            pipeline.beginTranslucents();
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            try {
                if (begun) {
                    pipeline.setPhase(WorldRenderingPhase.NONE);
                    pipeline.finalizeLevelRendering();
                }
            } finally {
                restore();
            }
        }

        private void restore() {
            closed = true;
            try {
                ProgramUniforms.clearActiveUniforms();
                ProgramSamplers.clearActiveSamplers();
                // The pack's composite passes leave sampler objects (shadow comparison among them) bound to low
                // texture units, which the streamed composite samples next.
                IrisRenderSystem.unbindAllSamplers();
            } finally {
                PortalClipState.set(previousPlane == PortalClipState.NONE ? null : previousPlane);
                PortalStencil.clipping(previousClipping);
                ImmediateState.isRenderingLevel = renderingLevel;
                ImmediateState.renderWithExtendedVertexFormat = extendedFormat;
                CapturedRenderingState state = CapturedRenderingState.INSTANCE;
                if (modelView != null) {
                    state.setGbufferModelView(modelView);
                }
                if (projection != null) {
                    state.setGbufferProjection(projection);
                }
                if (fogColor != null) {
                    state.setFogColor((float) fogColor.x, (float) fogColor.y, (float) fogColor.z);
                }
                state.setTickDelta(tickDelta);
                if (swapped) {
                    ((ClientWorldMinecraftAccess) minecraft).wormholes$mainRenderTarget(main);
                    if (level != null && minecraft.level == level) {
                        minecraft.level = camera;
                    }
                }
                ((IrisPortalPipelineAccess) Iris.getPipelineManager()).wormholes$pipeline(selected);
                rendering = false;
                biome = null;
                if (begun) {
                    main.bindWrite(true);
                    // The pack's final pass turns depth writes off; the streamed targets cleared next need them.
                    forceDepthWrites();
                }
            }
        }
    }

    /**
     * Building a pipeline writes the pack's block, entity and lighting settings into Iris's shared settings, which flags
     * a world reload whenever a dimension's directives differ from the main view's. The snapshot puts them back.
     */
    private static final class SettingsSnapshot {
        private final Field[] fields;
        private final Object[] values;

        private SettingsSnapshot(Field[] fields, Object[] values) {
            this.fields = fields;
            this.values = values;
        }

        static SettingsSnapshot capture() {
            List<Field> fields = new ArrayList<>();
            for (Field field : WorldRenderingSettings.class.getDeclaredFields()) {
                if (!Modifier.isStatic(field.getModifiers())) {
                    try {
                        field.setAccessible(true);
                        fields.add(field);
                    } catch (RuntimeException failure) {
                        LOGGER.debug("Iris setting {} is not restored after a portal pipeline build", field.getName(), failure);
                    }
                }
            }
            Field[] captured = fields.toArray(Field[]::new);
            Object[] values = new Object[captured.length];
            for (int index = 0; index < captured.length; index++) {
                try {
                    values[index] = captured[index].get(WorldRenderingSettings.INSTANCE);
                } catch (IllegalAccessException failure) {
                    captured[index] = null;
                }
            }
            return new SettingsSnapshot(captured, values);
        }

        void restore() {
            for (int index = 0; index < fields.length; index++) {
                Field field = fields[index];
                if (field == null) {
                    continue;
                }
                try {
                    field.set(WorldRenderingSettings.INSTANCE, values[index]);
                } catch (IllegalAccessException failure) {
                    LOGGER.debug("Unable to restore Iris setting {}", field.getName(), failure);
                }
            }
        }
    }
}
