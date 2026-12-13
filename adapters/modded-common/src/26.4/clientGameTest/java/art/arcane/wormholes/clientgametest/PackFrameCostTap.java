package art.arcane.wormholes.clientgametest;

import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.optics.frame.Similarity;
import art.arcane.optics.shape.ShapeDescriptor;
import art.arcane.optics.stream.EnvironmentState;
import art.arcane.wormholes.modded.client.ClientRenderAccess;
import art.arcane.wormholes.modded.client.render.PortalFramebufferScope;
import art.arcane.wormholes.modded.client.render.PortalTextureScope;
import art.arcane.wormholes.modded.client.render.iris.IrisMeshCamera;
import art.arcane.wormholes.modded.client.render.iris.IrisMeshFrame;
import art.arcane.wormholes.modded.client.render.iris.IrisViewPipelines;
import art.arcane.wormholes.modded.mixin.client.IrisPortalRenderingAccess;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.commands.GpuQueryPool;
import com.mojang.renderpearl.api.textures.GpuTexture;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.backend.IrisRenderPass;
import net.irisshaders.iris.mixin.LevelRendererAccessor;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.pipeline.WorldRenderingPipeline;
import net.irisshaders.iris.shadows.ShadowRenderTargets;
import net.irisshaders.iris.targets.RenderTarget;
import net.irisshaders.iris.targets.RenderTargets;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.joml.Matrix4f;
import org.joml.Vector4f;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.OptionalLong;

/**
 * Runs extra shader pack frames after the game's own pack frame, one per synthetic streamed camera, through the
 * per-view Iris pipelines the streamed views would use: pack clears, prepare, gbuffer phases with no geometry,
 * deferred, composite and final passes. It measures the fixed cost a pack frame per portal view adds (no shadow
 * terrain, no view geometry). Device timestamps bracket the game's level and pack frame and the extra frames, so their GPU
 * time is read apart from the frame pacing that bounds whole-frame spans. Each frame overwrites the main image, so screenshots taken while it runs are meaningless.
 * Render thread only.
 */
public final class PackFrameCostTap {
    private static final ThreadMXBean THREADS = ManagementFactory.getThreadMXBean();
    private static final String OVERWORLD = "minecraft:overworld";
    private static final List<IrisMeshCamera> CAMERAS = new ArrayList<>();
    private static final List<long[]> FRAMES = new ArrayList<>();
    private static final List<long[]> GPU = new ArrayList<>();
    private static final int MAX_FRAMES = 16;
    private static final int STAGES = 7;
    private static final int MAX_PASSES = 96;
    private static final GpuSlot[] SLOTS = new GpuSlot[8];
    private static final java.util.Map<String, long[]> PASSES = new java.util.LinkedHashMap<>();
    private static GpuSlot open;
    private static final Matrix4f VIEW = new Matrix4f();
    private static final Matrix4f PROJECTION = new Matrix4f();
    private static final Vector4f FOG = new Vector4f();
    private static final Vector4f NO_CLIP = new Vector4f(0.0F, 0.0F, 0.0F, 1.0F);
    private static float partialTicks;
    private static boolean cameraCaptured;
    private static boolean running;
    private static boolean recording;
    private static int drawn;
    private static boolean prepareOnly;
    private static boolean primed;
    private static final boolean PRIME = Boolean.getBoolean("wormholes.packFrameCost.prime");
    private static final boolean SHADOW = Boolean.getBoolean("wormholes.packFrameCost.shadow");
    private static CameraRenderState cameraState;
    private static float scissor = 1.0F;
    private static int targetWidth;
    private static int targetHeight;
    private static int extraFrame = -1;
    private static String failure = "";

    private PackFrameCostTap() {
    }

    static boolean supported() {
        return true;
    }

    /**
     * count extra pack frames per game frame; shared runs them all through one pipeline (one camera) instead of one pipeline per
     * camera; rect scissors every screen-sized pass to a centred rectangle of that fraction of the pass viewport per axis;
     * prepareOnly keeps the pipelines prepared without drawing.
     */
    static void configure(int count, boolean shared, float rect, boolean prepare) {
        CAMERAS.clear();
        IrisMeshCamera first = null;
        for (int index = 0; index < Math.min(count, MAX_FRAMES); index++) {
            if (shared && first != null) {
                CAMERAS.add(first);
                continue;
            }
            ApertureDescriptor aperture = new ApertureDescriptor(1000 + index * 16, 100, 1000, 2, true, 0, false, 3, 3, new long[] {0x1FFL},
                ShapeDescriptor.FULL, 0.0F, 0.0F, 0.0F, 0, 0, 0, 0, 0, 0, 0, 0, 0.0D, 0, 0L, List.of());
            IrisMeshCamera camera = new IrisMeshCamera(List.of(aperture), OVERWORLD, OVERWORLD, EnvironmentState.Skybox.OVERWORLD, Similarity.IDENTITY);
            CAMERAS.add(camera);
            first = camera;
        }
        scissor = rect;
        prepareOnly = prepare;
        primed = false;
        drawn = 0;
    }

    static int drawn() {
        return drawn;
    }

    static void recording(boolean on) {
        recording = on;
        if (on) {
            FRAMES.clear();
            GPU.clear();
            PASSES.clear();
        }
    }

    /** Per recorded frame: render-thread CPU nanoseconds of the extra pack frames, views drawn, views not yet prepared. */
    static List<long[]> frames() {
        return List.copyOf(FRAMES);
    }

    /**
     * Per measured frame: GPU nanoseconds from the level render to the end of the game's pack frame, of the extra pack frames, then the
     * extra frames' stages summed over the frames: clears, begin passes, prepare passes, deferred, composite, final.
     */
    static List<long[]> gpu() {
        return List.copyOf(GPU);
    }

    static String failure() {
        return failure;
    }

    /** Colour target bytes (main and alternate images) and shadow map size of the selected pack pipeline. */
    static String memory() {
        WorldRenderingPipeline selected = Iris.getPipelineManager().getPipelineNullable();
        if (!(selected instanceof IrisRenderingPipeline pipeline)) {
            return "none";
        }
        RenderTargets targets = ((IrisPortalRenderingAccess) pipeline).wormholes$renderTargets();
        long colour = 0L;
        int count = 0;
        StringBuilder formats = new StringBuilder();
        for (int index = 0; index < targets.getRenderTargetCount(); index++) {
            RenderTarget target = targets.get(index);
            if (target == null) {
                continue;
            }
            long bytes = 2L * target.getWidth() * target.getHeight() * target.getInternalFormat().toGpuFormat().blockSize();
            colour += bytes;
            count++;
            formats.append(index).append(':').append(target.getInternalFormat()).append(' ');
        }
        GpuTexture depth = targets.getDepthTexture();
        long depths = depth == null ? 0L : 3L * depth.getWidth(0) * depth.getHeight(0) * depth.getFormat().blockSize();
        String shadow = "none";
        long shadowBytes = 0L;
        try {
            Field field = IrisRenderingPipeline.class.getDeclaredField("shadowRenderTargets");
            field.setAccessible(true);
            ShadowRenderTargets shadows = (ShadowRenderTargets) field.get(pipeline);
            if (shadows != null) {
                int resolution = shadows.getResolution();
                int colours = 0;
                for (int index = 0; index < shadows.getRenderTargetCount(); index++) {
                    RenderTarget target = shadows.get(index);
                    if (target != null) {
                        colours++;
                        shadowBytes += 2L * resolution * resolution * target.getInternalFormat().toGpuFormat().blockSize();
                    }
                }
                shadowBytes += 2L * resolution * resolution * 4L;
                shadow = resolution + "x" + resolution + " colours=" + colours;
            }
        } catch (ReflectiveOperationException exception) {
            shadow = "unreadable " + exception;
        }
        return String.format(Locale.ROOT, "size=%dx%d colourTargets=%d colourMiB=%.1f depthMiB=%.1f shadow=%s shadowMiB=%.1f totalMiB=%.1f formats=[%s]",
            targets.getCurrentWidth(), targets.getCurrentHeight(), count, colour / 1048576.0D, depths / 1048576.0D, shadow,
            shadowBytes / 1048576.0D, (colour + depths + shadowBytes) / 1048576.0D, formats.toString().trim());
    }

    static String pipelines() {
        IrisViewPipelines.Diagnostics diagnostics = IrisViewPipelines.diagnostics();
        return "cached=" + diagnostics.cached() + " creations=" + diagnostics.creations() + " drawCreations=" + diagnostics.drawCreations()
            + " preparations=" + diagnostics.preparations() + " evictions=" + diagnostics.evictions() + " destructions=" + diagnostics.destructions()
            + " creationMs=" + diagnostics.creationNanos() / 1_000_000L + " drawCreationMs=" + diagnostics.drawCreationNanos() / 1_000_000L;
    }

    public static void camera(CameraRenderState camera) {
        if (running) {
            return;
        }
        VIEW.set(camera.viewRotationMatrix);
        PROJECTION.set(camera.projectionMatrix);
        FOG.set(camera.fogData.color);
        partialTicks = camera.cameraEntityPartialTicks;
        cameraState = camera;
        cameraCaptured = true;
        open = null;
        for (int index = 0; index < SLOTS.length; index++) {
            if (SLOTS[index] == null) {
                SLOTS[index] = new GpuSlot();
            }
            if (!SLOTS[index].pending) {
                open = SLOTS[index];
                RenderSystem.getDevice().createCommandEncoder().writeTimestamp(open.pool, 0);
                return;
            }
        }
    }

    public static void finished(IrisRenderingPipeline pipeline) {
        if (running || !cameraCaptured || pipeline != Iris.getPipelineManager().getPipelineNullable()) {
            return;
        }
        running = true;
        long started = THREADS.getCurrentThreadCpuTime();
        int frames = 0;
        int waiting = 0;
        GpuSlot slot = open;
        if (slot != null) {
            RenderSystem.getDevice().createCommandEncoder().writeTimestamp(slot.pool, 1);
        }
        try {
            if (!CAMERAS.isEmpty()) {
                IrisViewPipelines.beginMeshPreparation();
                List<IrisMeshCamera> ready = new ArrayList<>(CAMERAS.size());
                for (IrisMeshCamera camera : CAMERAS) {
                    if (IrisViewPipelines.prepareMesh(camera)) {
                        ready.add(camera);
                    } else {
                        waiting++;
                    }
                }
                // priming: one frame through a freshly prepared pipeline, so its targets are allocated, fully cleared and set up before a view needs it
                boolean prime = prepareOnly && PRIME && !primed && !ready.isEmpty();
                primed |= prime;
                for (IrisMeshCamera camera : prepareOnly ? (prime ? List.of(ready.getFirst()) : List.<IrisMeshCamera>of()) : ready) {
                    extraFrame = frames;
                    stamp(0);
                    IrisMeshFrame.View view = new IrisMeshFrame.View(camera, new Matrix4f(VIEW), new Matrix4f(PROJECTION), new Vector4f(FOG),
                        NO_CLIP, partialTicks);
                    try (PortalTextureScope textures = PortalTextureScope.capture();
                         PortalFramebufferScope framebuffer = PortalFramebufferScope.capture();
                         IrisMeshFrame frame = IrisMeshFrame.open(view)) {
                        if (SHADOW && frames == 0 && Iris.getPipelineManager().getPipelineNullable() instanceof IrisRenderingPipeline rendering) {
                            // one shadow pass per dimension per frame, drawn from the main level's terrain at the main camera: the cost a view's shadow pass has
                            pass("shadow");
                            rendering.renderShadows((LevelRendererAccessor) Minecraft.getInstance().levelRenderer, Minecraft.getInstance().gameRenderer.mainCamera(), cameraState);
                        }
                        frame.content(VIEW);
                        frame.translucents();
                    }
                    stamp(6);
                    pass("end");
                    extraFrame = -1;
                    frames++;
                }
            }
        } catch (RuntimeException exception) {
            failure = exception.toString();
            CAMERAS.clear();
        } finally {
            running = false;
            extraFrame = -1;
            drawn = prepareOnly ? CAMERAS.size() - waiting : frames;
            if (slot != null) {
                RenderSystem.getDevice().createCommandEncoder().writeTimestamp(slot.pool, 2);
                slot.frames = frames;
                slot.pending = true;
                slot.recorded = recording;
                open = null;
            }
            if (recording) {
                FRAMES.add(new long[] {THREADS.getCurrentThreadCpuTime() - started, frames, waiting});
            }
            poll();
        }
    }

    /** Stage boundary inside the extra frame being drawn: 1 clears, 2 begin passes, 3 prepare, 4 deferred, 5 composite; 0 and 6 from the tap. */
    public static void stamp(int stage) {
        GpuSlot slot = open;
        if (!running || extraFrame < 0 || slot == null) {
            return;
        }
        RenderSystem.getDevice().createCommandEncoder().writeTimestamp(slot.pool, 3 + extraFrame * STAGES + stage);
    }

    /** GPU time per pass of the first extra frame in each recorded game frame, from one pass start to the next: name=mean ms (count). */
    static String passes() {
        StringBuilder text = new StringBuilder();
        for (java.util.Map.Entry<String, long[]> entry : PASSES.entrySet()) {
            long[] sum = entry.getValue();
            text.append(String.format(Locale.ROOT, "%s=%.3f ", entry.getKey(), sum[1] == 0 ? 0.0D : sum[0] / (double) sum[1] / 1.0E6D));
        }
        return text.toString().trim();
    }

    private static final java.util.Set<String> SKIPPED = java.util.Set.of(System.getProperty("wormholes.packFrameCost.skip", "").split(","));

    /** Whether an extra frame leaves out the named pass (wormholes.packFrameCost.skip), to separate passes the timestamps cannot. */
    public static boolean skipped(String name) {
        return running && extraFrame >= 0 && SKIPPED.contains(name);
    }

    /** Marks the start of a pass of the first extra frame. */
    public static void pass(String name) {
        GpuSlot slot = open;
        if (!running || extraFrame != 0 || slot == null || slot.passNames.size() >= MAX_PASSES - 1) {
            return;
        }
        RenderSystem.getDevice().createCommandEncoder().writeTimestamp(slot.passPool, slot.passNames.size());
        slot.passNames.add(name);
    }

    public static void target(int width, int height) {
        targetWidth = width;
        targetHeight = height;
    }

    /** Scissors a screen-sized pass of an extra frame to the configured rectangle inside its viewport. */
    public static void scissor(IrisRenderPass pass, int x, int y, int width, int height) {
        if (!running || extraFrame < 0 || scissor >= 1.0F) {
            return;
        }
        com.mojang.blaze3d.pipeline.RenderTarget main = ClientRenderAccess.mainTarget(Minecraft.getInstance());
        // screen-proportional targets (full, half, third or quarter size) follow the view's rectangle; fixed-size ones (sky maps, atlases) do not
        boolean proportional = Math.abs((long) targetWidth * main.height - (long) targetHeight * main.width) <= main.width && targetWidth * 5 >= main.width;
        if (!proportional) {
            return;
        }
        int w = Math.max(1, Math.round(width * scissor));
        int h = Math.max(1, Math.round(height * scissor));
        pass.enableScissor(x + (width - w) / 2, y + (height - h) / 2, w, h);
    }

    private static void poll() {
        double period = RenderSystem.getDevice().getDeviceInfo().timestampPeriod();
        for (GpuSlot slot : SLOTS) {
            if (slot == null || !slot.pending) {
                continue;
            }
            int count = 3 + slot.frames * STAGES;
            OptionalLong[] values = slot.pool.getValues(0, count);
            boolean present = true;
            for (OptionalLong value : values) {
                present &= value.isPresent();
            }
            if (present) {
                slot.pending = false;
                if (slot.recorded) {
                    long[] sample = new long[8];
                    sample[0] = Math.round((values[1].getAsLong() - values[0].getAsLong()) * period);
                    sample[1] = Math.round((values[2].getAsLong() - values[1].getAsLong()) * period);
                    for (int frame = 0; frame < slot.frames; frame++) {
                        int base = 3 + frame * STAGES;
                        for (int stage = 1; stage < STAGES; stage++) {
                            sample[1 + stage] += Math.round((values[base + stage].getAsLong() - values[base + stage - 1].getAsLong()) * period);
                        }
                    }
                    GPU.add(sample);
                    int passes = slot.passNames.size();
                    if (passes > 1) {
                        OptionalLong[] marks = slot.passPool.getValues(0, passes);
                        boolean marked = true;
                        for (OptionalLong mark : marks) {
                            marked &= mark.isPresent();
                        }
                        if (marked) {
                            for (int index = 0; index < passes - 1; index++) {
                                String name = index + ":" + slot.passNames.get(index);
                                long[] sum = PASSES.computeIfAbsent(name, key -> new long[2]);
                                sum[0] += Math.round((marks[index + 1].getAsLong() - marks[index].getAsLong()) * period);
                                sum[1]++;
                            }
                        }
                    }
                }
                slot.passNames.clear();
            }
        }
    }

    private static final class GpuSlot {
        private final GpuQueryPool pool = RenderSystem.getDevice().createTimestampQueryPool(3 + MAX_FRAMES * STAGES);
        private final GpuQueryPool passPool = RenderSystem.getDevice().createTimestampQueryPool(MAX_PASSES);
        private final List<String> passNames = new ArrayList<>();
        private boolean pending;
        private int frames;
        private boolean recorded;
    }
}
