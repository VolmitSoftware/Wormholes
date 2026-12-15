package art.arcane.wormholes.modded.client.render.metal;

import art.arcane.optics.stream.EnvironmentState;
import art.arcane.wormholes.modded.client.render.StreamedShading;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.commands.RenderPassDescriptor;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.renderpearl.frontend.FrontendCommandEncoder;
import net.minecraft.util.Util;
import net.minecraft.world.level.dimension.DimensionType;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.joml.Vector4fc;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * Metal Shaders shading streamed portal views. Metal Shaders is forward-shaded around one camera and has no second
 * view, so Wormholes keeps its own cameras, targets and pipelines and feeds them through the two extension points the
 * mod offers: a pass redirector, which compiles the pipelines of a pass into Wormholes' RGBA16F portal targets for
 * Metal Shaders' HDR format, and the per-pipeline MSL registry, which lights the portal block pipelines with Metal
 * Shaders' own functions and traces the portal sky along the portal camera. The composite pipelines get identity
 * variants so linear radiance reaches the main HDR target untouched. A Wormholes pipeline Metal Shaders fails to build is
 * not asked for again this session: a failed sky leaves views on the game's sky, any other failure on the game's lighting.
 */
public final class MetalStreamedShading implements StreamedShading {
    public static final MetalStreamedShading INSTANCE = new MetalStreamedShading();
    private static final Logger LOGGER = LoggerFactory.getLogger(MetalStreamedShading.class);
    private static final String PASS_PREFIX = "Wormholes";
    private static final String PIPELINE_PREFIX = "wormholes:";
    private static final String SKY_PIPELINE = "wormholes:portal_sky";
    private static final String PULLED_SUFFIX = "+p";
    private static final int REDIRECTOR_ORDER = 10;
    private static final String[] LAYERS = {"solid", "cutout", "translucent"};
    private static final String[] SHAPES = {"", "_reflected"};
    private static final String[] SAMPLINGS = {"", "_rgss"};
    private static final List<String> BLOCK_UNIFORMS = List.of("Portal", "DynamicTransforms", "Fog", "Sampler0", "PortalShadow");
    private static final List<String> SKY_UNIFORMS = List.of("DynamicTransforms", "Fog");
    private static final int VIEW = 0;
    private static final int PROJECTION = 64;
    private static final int VIEW_PROJECTION = 128;
    private static final int INVERSE_VIEW_PROJECTION = 192;
    private static final int PREVIOUS_VIEW_PROJECTION = 256;
    private static final int CAMERA_BLOCK = 448;
    private static final int CAMERA_FRACTION = 464;
    private static final int SUN_DIRECTION_WORLD = 480;
    private static final int SUN_DIRECTION_VIEW = 496;
    private static final int SCREEN = 848;
    private static final int JITTER = 896;
    /** ShadeFrame.ambientAway.w, which Metal Shaders leaves 0: 1 in another dimension's frame, whose sky the camera's look-up table is not. */
    private static final int FOREIGN_FRAME = 956;
    private static final int FLAGS = 960;
    private static final int FLAGS2 = 976;
    private MetalShadersApi api;
    private boolean prepared;
    private boolean failed;
    private boolean shadesWater;
    private boolean skyShaded;
    private boolean foreignSky;
    private int failuresSeen;
    private final ByteBuffer frame = ByteBuffer.allocateDirect(FRAME_BYTES).order(ByteOrder.LITTLE_ENDIAN);
    private final Matrix4f viewProjection = new Matrix4f();
    private final Matrix4f inverseViewProjection = new Matrix4f();
    private final Vector3f sunDirection = new Vector3f();
    private final MetalCloudTextures cloudTextures = new MetalCloudTextures();
    private MetalDimensionFrames dimensions;
    private int foreign = -1;

    private MetalStreamedShading() {
    }

    @Override
    public String name() {
        return "metal_shaders";
    }

    @Override
    public void prepare() {
        RenderSystem.assertOnRenderThread();
        if (prepared || failed) {
            return;
        }
        try {
            api = MetalShadersApi.bind();
            dimensions = MetalDimensionFrames.bind();
            String clouds = api.source("clouds.metal");
            MetalPortalMsl msl = new MetalPortalMsl(api.prelude(), api.waterOn() ? api.weatherPrelude() + "\n" + api.waterPrelude() : "", clouds,
                api.source("sky_lut.metal"));
            for (String layer : LAYERS) {
                UnaryOperator<String> fragment = layer.equals("translucent") ? msl::translucentFragment : msl::blockFragment;
                for (String shape : SHAPES) {
                    for (String sampling : SAMPLINGS) {
                        api.register("wormholes:portal_" + layer + shape + sampling, msl::blockVertex, fragment, BLOCK_UNIFORMS);
                    }
                }
            }
            shadesWater = msl.shadesWater();
            String cloudSkyMismatch = MetalPortalMsl.cloudSkyMismatch(clouds);
            skyShaded = cloudSkyMismatch == null;
            foreignSky = msl.foreignSky();
            if (!foreignSky) {
                LOGGER.warn("Views into the overworld from another dimension draw the game's sky: this Metal Shaders build's sky look-up table pass has another shape");
            }
            if (skyShaded) {
                cloudTextures.prepare(Util.backgroundExecutor());
                api.register(SKY_PIPELINE, source -> msl.skyVertex(), source -> msl.skyFragment(), SKY_UNIFORMS);
            } else {
                LOGGER.warn("Streamed portal views draw the game's sky: this Metal Shaders build's cloud march does not fit the portal sky ({})", cloudSkyMismatch);
            }
            for (String passthrough : List.of("wormholes:portal_composite", "wormholes:portal_composite_shape", "wormholes:portal_layer", "wormholes:portal_direct",
                "wormholes:portal_motion", "wormholes:portal_motion_shape", "wormholes:portal_scene_depth")) {
                api.register(passthrough, UnaryOperator.identity(), UnaryOperator.identity(), List.of());
            }
            failuresSeen = api.failedVariants().size();
            api.addRedirector(REDIRECTOR_ORDER, this::redirect);
            prepared = true;
            LOGGER.info("Streamed portal views shade through Metal Shaders: HDR shading {}", api.hdrShadingActive() ? "active" : "inactive");
        } catch (ReflectiveOperationException | RuntimeException failure) {
            failed = true;
            api = null;
            dimensions = null;
            LOGGER.error("Metal Shaders is installed but Wormholes could not drive its shading; streamed views keep the game's lighting", failure);
        }
    }

    @Override
    public boolean active() {
        if (!prepared) {
            return false;
        }
        retireFailedPipelines();
        return prepared && api.hdrShadingActive();
    }

    /**
     * Reads the pipelines Metal Shaders failed to build since the last look. It rebuilds a failed variant on every request,
     * so a failed portal sky turns the shaded sky off and any other failed Wormholes pipeline turns the shading off.
     */
    private void retireFailedPipelines() {
        Set<String> failedNames = api.failedVariants();
        int size = failedNames.size();
        if (size == failuresSeen) {
            return;
        }
        failuresSeen = size;
        for (String name : failedNames) {
            if (!name.startsWith(PIPELINE_PREFIX)) {
                continue;
            }
            String pipeline = name.endsWith(PULLED_SUFFIX) ? name.substring(0, name.length() - PULLED_SUFFIX.length()) : name;
            if (pipeline.equals(SKY_PIPELINE)) {
                if (skyShaded) {
                    skyShaded = false;
                    LOGGER.warn("Metal Shaders could not build the portal sky; streamed views draw the game's sky this session");
                }
            } else if (prepared) {
                prepared = false;
                failed = true;
                LOGGER.error("Metal Shaders could not build {}; streamed views keep the game's lighting this session", pipeline);
            }
        }
    }

    @Override
    public RenderPass.RenderArea worldViewport(int width, int height) {
        return api.worldViewport(width, height);
    }

    @Override
    public GpuFormat colorFormat() {
        return active() ? GpuFormat.RGBA16_FLOAT : GpuFormat.RGBA8_UNORM;
    }

    /**
     * Metal Shaders draws the overworld's sky and the End's (with its dims module on) from the frame and look a view
     * carries, so a view into either gets the mod's sky whatever the camera is under; any other sky stays the game's.
     */
    @Override
    public int skyKind(DimensionType.Skybox camera, DimensionType.Skybox destination) {
        retireFailedPipelines();
        if (!skyShaded) {
            return SKY_NONE;
        }
        int kind = switch (destination) {
            case END -> api.dimsOn() ? SKY_END : SKY_NONE;
            case OVERWORLD -> camera == destination || foreignSky && lights(MetalDimensionFrames.dimension(destination)) ? SKY_OVERWORLD : SKY_NONE;
            default -> SKY_NONE;
        };
        try {
            return kind != SKY_NONE && cloudTextures.uploadIfReady() ? kind : SKY_NONE;
        } catch (RuntimeException failure) {
            skyShaded = false;
            cloudTextures.close();
            LOGGER.warn("Could not prepare Metal portal clouds, using the game's sky", failure);
            return SKY_NONE;
        }
    }

    /**
     * Its per-pixel light is the camera's dimension's; a view into another kind of sky takes that dimension's own frame
     * ({@link #writeFrame}) where Metal Shaders can light it, and otherwise keeps the game's light, converted.
     */
    @Override
    public int shadeMode(boolean sameLevel, DimensionType.Skybox camera, DimensionType.Skybox destination, int depth) {
        if (destination != camera) {
            return lights(MetalDimensionFrames.dimension(destination)) ? SHADE_LIT_FOREIGN : SHADE_VANILLA;
        }
        return sameLevel && depth == 0 ? SHADE_LIT_SHADOWED : SHADE_LIT;
    }

    /**
     * Metal Shaders' live cloud parameters with the four camera-position fields recomputed for the view's camera in the
     * destination: the camera height, the camera in the weather map's and the noise volume's wrapped spaces (wind
     * included) and in the cirrus map's rotated space. The march reads nothing else about the camera.
     */
    @Override
    public void writeClouds(ByteBuffer out, double cameraX, double cameraY, double cameraZ) {
        ByteBuffer packed = foreign == 0 ? dimensions.overworldClouds() : api.cloudsPacked();
        if (packed == null) {
            // Disabled clouds. Do not inherit a previous view's march settings.
            for (int offset = 0; offset < CLOUD_BYTES; offset += Long.BYTES) {
                out.putLong(0);
            }
            return;
        }
        int start = out.position();
        out.put(packed.duplicate().clear().limit(CLOUD_BYTES));
        if (foreign != 0 && api.cloudVanillaCells()) {
            return;
        }
        MetalDestinationClouds.writeCamera(out, start, cameraX, cameraY, cameraZ, api.cloudWind());
    }

    @Override
    public void bindSky(RenderPass pass) {
        GpuSampler sampler = RenderSystem.getSamplerCache().getRepeat(FilterMode.LINEAR);
        pass.setUniform("CloudWeather", cloudTextures.weather(), sampler);
        pass.setUniform("CloudNoise", cloudTextures.noise(), sampler);
    }

    @Override
    public boolean shadesWater() {
        return prepared && shadesWater;
    }

    /**
     * Metal Shaders' live frame with its camera replaced by the view's: the rotation and the unclipped projection of the
     * view (so its water projects, reflects and reads depth inside the view's own target, whose scene depth
     * {@link #captureScene} hands over in that projection), the camera's position in the destination (so
     * waves, caustics and haze heights follow the destination), the target's size, and no temporal jitter or history.
     * A view into another kind of sky gets that dimension's frame instead, shared by every view into it this frame
     * ({@link MetalDimensionFrames}), and {@link #writeLook} then writes that dimension's look.
     */
    @Override
    public void writeFrame(ByteBuffer out, Matrix4fc view, Matrix4fc projection, double cameraX, double cameraY, double cameraZ, int width, int height,
                           DimensionType.Skybox destination, EnvironmentState environment) {
        frame.clear();
        api.packFrame(frame);
        int target = MetalDimensionFrames.dimension(destination);
        foreign = -1;
        if (target != frame.getInt(FLAGS) && lights(target)) {
            frame.clear();
            frame.put(dimensions.frame(target, environment, cameraX, cameraY, cameraZ));
            foreign = target;
        }
        viewProjection.set(projection).mul(view);
        inverseViewProjection.set(viewProjection).invert();
        view.get(VIEW, frame);
        projection.get(PROJECTION, frame);
        viewProjection.get(VIEW_PROJECTION, frame);
        inverseViewProjection.get(INVERSE_VIEW_PROJECTION, frame);
        viewProjection.get(PREVIOUS_VIEW_PROJECTION, frame);
        double blockX = Math.floor(cameraX);
        double blockY = Math.floor(cameraY);
        double blockZ = Math.floor(cameraZ);
        frame.putFloat(CAMERA_BLOCK, (float) blockX).putFloat(CAMERA_BLOCK + 4, (float) blockY).putFloat(CAMERA_BLOCK + 8, (float) blockZ);
        frame.putFloat(CAMERA_FRACTION, (float) (cameraX - blockX)).putFloat(CAMERA_FRACTION + 4, (float) (cameraY - blockY))
            .putFloat(CAMERA_FRACTION + 8, (float) (cameraZ - blockZ)).putFloat(CAMERA_FRACTION + 12, (float) (cameraY - environment.world().seaLevel()));
        sunDirection.set(frame.getFloat(SUN_DIRECTION_WORLD), frame.getFloat(SUN_DIRECTION_WORLD + 4), frame.getFloat(SUN_DIRECTION_WORLD + 8));
        view.transformDirection(sunDirection);
        frame.putFloat(SUN_DIRECTION_VIEW, sunDirection.x).putFloat(SUN_DIRECTION_VIEW + 4, sunDirection.y).putFloat(SUN_DIRECTION_VIEW + 8, sunDirection.z)
            .putFloat(SUN_DIRECTION_VIEW + 12, 0.0f);
        frame.putFloat(SCREEN, width).putFloat(SCREEN + 4, height).putFloat(SCREEN + 8, 1.0f / width).putFloat(SCREEN + 12, 1.0f / height);
        frame.putFloat(JITTER, 0.0f).putFloat(JITTER + 4, 0.0f).putFloat(JITTER + 8, 0.0f).putFloat(JITTER + 12, 0.0f);
        // Views can straddle the waterline even when they share the same dimension frame.
        EnvironmentState.EyeMedium medium = environment.world().eyeMedium();
        frame.putInt(FLAGS + 4, MetalDimensionFrames.fogType(medium));
        frame.putInt(FLAGS2 + 4, medium == EnvironmentState.EyeMedium.WATER ? 1 : 0);
        frame.putFloat(FOREIGN_FRAME, foreign < 0 ? 0.0f : 1.0f);
        frame.position(0).limit(FRAME_BYTES);
        out.put(frame);
    }

    @Override
    public void writeLook(ByteBuffer out) {
        if (foreign < 0) {
            for (int offset = 0; offset < LOOK_BYTES; offset += Float.BYTES) {
                out.putFloat(0.0f);
            }
            return;
        }
        out.put(dimensions.look(foreign));
    }

    /**
     * Whether Metal Shaders can light a view into this dimension without the camera in it: the overworld always (its sun,
     * sky and look from its own frame, with a portal-local map for terrain shadows),
     * the Nether and the End through its dims module when that is on.
     */
    private boolean lights(int destination) {
        return dimensions != null && (destination == 0 || api.dimsOn());
    }

    @Override
    public void captureScene() {
        if (!active()) {
            return;
        }
        CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
        if (encoder instanceof FrontendCommandEncoder frontend) {
            api.captureWater(frontend.backend());
        }
    }

    /**
     * A Wormholes pass into one of its RGBA16F portal targets keeps its attachments, area and depth, but its pipelines
     * compile for Metal Shaders' HDR format, which is what makes the mod rewrite them; an explicit clear colour is
     * converted the way Metal Shaders converts the game's own clears.
     */
    private Object redirect(RenderPassDescriptor descriptor) {
        if (!active()) {
            return null;
        }
        String label = descriptor.label().get();
        if (label == null || !label.startsWith(PASS_PREFIX)) {
            return null;
        }
        RenderPassDescriptor.Attachment attachment = null;
        for (RenderPassDescriptor.Attachment candidate : descriptor.attachments()) {
            if (candidate.textureView().texture().getFormat().hasColorAspect()) {
                if (attachment != null) {
                    return null;
                }
                attachment = candidate;
            }
        }
        if (attachment == null) {
            return null;
        }
        GpuTextureView view = attachment.textureView();
        GpuTexture texture = view.texture();
        if (view.baseMipLevel() != 0 || texture.getFormat() != GpuFormat.RGBA16_FLOAT) {
            return null;
        }
        float[][] clears = null;
        RenderPassDescriptor.Attachment.ClearValue clear = attachment.clearValue();
        if (clear != null && clear.color() != null) {
            Vector4fc color = clear.color();
            float[] scene = api.ldrToHdr(color.x(), color.y(), color.z());
            clears = new float[][] {{scene[0], scene[1], scene[2], color.w()}};
        }
        return api.redirect(new long[] {api.textureHandle(texture)}, clears, texture.getWidth(0), texture.getHeight(0),
            new int[] {MetalShadersApi.RGBA16_FLOAT});
    }
}
