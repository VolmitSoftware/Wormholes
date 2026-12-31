package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.optics.math.Vec3d;
import art.arcane.wormholes.modded.client.ClientRenderAccess;
import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.mixin.client.CameraPoseAccess;
import art.arcane.wormholes.modded.mixin.client.PortalGameRendererAccess;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.resource.CrossFrameResourcePool;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.TextureFilteringMethod;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.client.renderer.state.OptionsRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/** The steps of a level render whose signatures differ between game versions. */
final class LevelCalls {
    private static final ViewClouds CLOUDS = new ViewClouds();

    private LevelCalls() {
    }

    static void beginFrame() {
        CLOUDS.beginFrame();
    }

    static void close() {
        CLOUDS.close();
    }

    /** Fills the camera state of a layer and returns its fog. */
    static FogData prepare(CameraRenderState target, CameraRenderState outer, DestinationCamera camera, PortalView view, Vec3 eye, Matrix4f rotation,
                           Matrix4f projection, Frustum frustum, ClientLevel level, float partialTicks) {
        Minecraft minecraft = Minecraft.getInstance();
        GameRenderer renderer = minecraft.gameRenderer;
        CameraPoseAccess pose = (CameraPoseAccess) (Camera) camera;
        // The eye can sit inside the block the opening stands in, which is not what the view looks through.
        Vec3d sample = view.exit().fogSample(new Vec3d(eye.x, eye.y, eye.z));
        pose.wormholes$position(new Vec3(sample.x(), sample.y(), sample.z()));
        try {
            pose.wormholes$fogType(pose.wormholes$calculateFogType());
        } finally {
            pose.wormholes$position(eye);
        }
        FogData fog = ((PortalGameRendererAccess) renderer).wormholes$fogRenderer().setupFog(camera, minecraft.options.getEffectiveRenderDistance(),
            minecraft.getDeltaTracker(), renderer.bossOverlayWorldDarkening(partialTicks), level, false);
        fillCamera(target, outer, camera, eye, rotation, projection, frustum, fog);
        return fog;
    }

    static void globals(LayerResources resources, ClientLevel level, Vec3 eye, float partialTicks) {
        Minecraft minecraft = Minecraft.getInstance();
        RenderTarget main = ClientRenderAccess.mainTarget(minecraft);
        OptionsRenderState options = ClientRenderAccess.gameState(minecraft).optionsRenderState;
        resources.globals().update(main.width, main.height, options.glintStrength, level.getGameTime(), partialTicks,
            options.menuBackgroundBlurriness, eye, options.textureFiltering == TextureFilteringMethod.RGSS);
    }

    static void extract(LevelEngine engine, LevelRenderState state, ClientLevel level, boolean home, Vec3 eye, DestinationCamera camera,
                        float partialTicks) {
        DeltaTracker tracker = Minecraft.getInstance().getDeltaTracker();
        if (home) {
            engine.extractor().extract(tracker, camera, partialTicks);
        } else {
            WormholesClient.instance().seamlessTravel().residents().extractParticles(level, eye,
                () -> engine.extractor().extract(tracker, camera, partialTicks));
        }
        state.playerCompiledSectionCallback = null;
        state.shouldShowEntityOutlines = false;
    }

    /** Whether something in the extracted level moves on its own. */
    static boolean animated(LevelRenderState state) {
        return !state.entityRenderStates.isEmpty() || !state.blockEntityRenderStates.isEmpty() || !state.particlesRenderState.particles.isEmpty()
            || !state.blockBreakingRenderStates.isEmpty() || !state.weatherRenderState.rainColumns.isEmpty()
            || !state.weatherRenderState.snowColumns.isEmpty();
    }

    static void draw(LevelEngine engine, LevelRenderState state, Matrix4f rotation, FogData fog) {
        CrossFrameResourcePool pool = ((PortalGameRendererAccess) Minecraft.getInstance().gameRenderer).wormholes$resourcePool();
        CLOUDS.lend(engine.renderer(),
            () -> engine.renderer().render(pool, false, state.cameraRenderState, RenderSystem.getShaderFog(), false));
    }

    private static void fillCamera(CameraRenderState target, CameraRenderState outer, DestinationCamera camera, Vec3 eye, Matrix4f rotation,
                                   Matrix4f projection, Frustum frustum, FogData fog) {
        target.initialized = true;
        target.isPanoramicMode = false;
        target.isFrustumCaptured = true;
        target.isFirstPerson = outer.isFirstPerson;
        target.smartCull = false;
        target.cameraEntityPartialTicks = outer.cameraEntityPartialTicks;
        target.pos = eye;
        target.blockPos = BlockPos.containing(eye);
        target.xRot = camera.xRot();
        target.yRot = camera.yRot();
        target.orientation.set(camera.rotation());
        target.cullFrustum.set(frustum);
        target.fogType = camera.getFogType();
        target.fogData = fog;
        target.hudFov = outer.hudFov;
        target.depthFar = outer.depthFar;
        target.projectionMatrix.set(projection);
        target.viewRotationMatrix.set(rotation);
        target.entityRenderState = outer.entityRenderState;
    }
}
