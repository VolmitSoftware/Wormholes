package art.arcane.wormholes.modded.client.render.dh;

import art.arcane.wormholes.modded.client.render.PortalShaders;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.seibel.distanthorizons.api.DhApi;
import com.seibel.distanthorizons.api.objects.DhApiResult;
import net.irisshaders.iris.uniforms.CapturedRenderingState;
import net.minecraft.client.renderer.ShaderInstance;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL33C;

/**
 * Makes a shaded view's terrain hide the Distant Horizons LODs behind it in the view's translucent LOD pass. A shader
 * pack's DH water program is depth tested against DH's own depth buffer, which holds only the opaque LODs, and relies
 * on the pack to drop fragments behind the game's terrain; when that check misses the view's terrain, distant water
 * draws over the near terrain as a band along the horizon. Writing the view's opaque terrain depth into DH's depth
 * buffer, moved into the projection the pack's DH programs draw with, lets the depth test itself reject them. Only
 * pixels the terrain covers change, which the pack's composite passes already treat as terrain. Render thread only;
 * Iris and Distant Horizons must both be present.
 */
final class DhTerrainOccluder {
    /** Off while the depth is written: the portal and near clip planes, which this quad does not write, and the rest. */
    private static final int[] CAPABILITIES = {GL30C.GL_CLIP_DISTANCE0, GL30C.GL_CLIP_DISTANCE1, GL11C.GL_SCISSOR_TEST,
        GL11C.GL_BLEND, GL11C.GL_CULL_FACE, GL11C.GL_DEPTH_TEST};
    private static final int BLEND = 3;

    private static int framebuffer;

    private DhTerrainOccluder() {
    }

    /** Writes {@code target}'s depth, drawn with the current Iris projection, into DH's depth buffer. */
    static void occlude(RenderTarget target) {
        ShaderInstance shader = PortalShaders.get(PortalShaders.LOD_OCCLUDER);
        Matrix4f lodProjection = DhClipPlanes.packProjection();
        DhApiResult<Integer> depth = DhApi.Delayed.renderProxy == null ? null : DhApi.Delayed.renderProxy.getDhDepthTextureId();
        if (shader == null || lodProjection == null || depth == null || !depth.success || depth.payload == null || depth.payload <= 0) {
            return;
        }
        // DH and the pack's passes change GL state behind the game's state cache, so it is set and put back directly.
        int previous = GL11C.glGetInteger(GL30C.GL_FRAMEBUFFER_BINDING);
        int[] viewport = new int[4];
        GL11C.glGetIntegerv(GL11C.GL_VIEWPORT, viewport);
        boolean[] enabled = new boolean[CAPABILITIES.length];
        for (int index = 0; index < CAPABILITIES.length; index++) {
            enabled[index] = GL11C.glIsEnabled(CAPABILITIES[index]);
            GL11C.glDisable(CAPABILITIES[index]);
        }
        int depthFunc = GL11C.glGetInteger(GL11C.GL_DEPTH_FUNC);
        // The pack's passes leave sampler objects, shadow comparison among them, on low texture units.
        int activeTexture = GL11C.glGetInteger(GL13C.GL_ACTIVE_TEXTURE);
        GL13C.glActiveTexture(GL13C.GL_TEXTURE0);
        int sampler = GL11C.glGetInteger(GL33C.GL_SAMPLER_BINDING);
        GL13C.glActiveTexture(activeTexture);
        boolean depthMask = GL11C.glGetBoolean(GL11C.GL_DEPTH_WRITEMASK);
        bind(depth.payload);
        GL11C.glViewport(0, 0, target.width, target.height);
        GL11C.glEnable(GL11C.GL_DEPTH_TEST);
        GL11C.glDepthFunc(GL11C.GL_LESS);
        shader.setSampler("DepthSampler", target.getDepthTextureId());
        shader.safeGetUniform("ViewProjInverse").set(new Matrix4f(CapturedRenderingState.INSTANCE.getGbufferProjection()).invert());
        shader.safeGetUniform("LodProjMat").set(lodProjection);
        shader.apply();
        GL33C.glBindSampler(0, 0);
        // Iris locks depth and colour writes for the game's own shaders while a pack renders the level.
        GL11C.glDepthMask(true);
        BufferBuilder builder = RenderSystem.renderThreadTesselator().getBuilder();
        builder.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION);
        builder.vertex(-1.0D, -1.0D, 0.0D).endVertex();
        builder.vertex(1.0D, -1.0D, 0.0D).endVertex();
        builder.vertex(1.0D, 1.0D, 0.0D).endVertex();
        builder.vertex(-1.0D, 1.0D, 0.0D).endVertex();
        BufferUploader.draw(builder.end());
        shader.clear();
        GL33C.glBindSampler(0, sampler);
        GL11C.glDepthMask(depthMask);
        GL11C.glDepthFunc(depthFunc);
        for (int index = 0; index < CAPABILITIES.length; index++) {
            enable(CAPABILITIES[index], enabled[index]);
        }
        // The shader's blend mode went through the cache; toggling brings the cache back in line with GL.
        if (enabled[BLEND]) {
            GlStateManager._disableBlend();
            GlStateManager._enableBlend();
        } else {
            GlStateManager._enableBlend();
            GlStateManager._disableBlend();
        }
        GL11C.glViewport(viewport[0], viewport[1], viewport[2], viewport[3]);
        GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, previous);
    }

    /**
     * Binds a depth-only framebuffer over DH's depth texture. DH replaces the texture whenever the game's target resizes
     * and a new texture can reuse a deleted one's name, so it is attached again on every use.
     */
    private static void bind(int depthTexture) {
        if (framebuffer == 0) {
            framebuffer = GlStateManager.glGenFramebuffers();
        }
        GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, framebuffer);
        GlStateManager._glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_DEPTH_ATTACHMENT, GL11C.GL_TEXTURE_2D, depthTexture, 0);
        GL11C.glDrawBuffer(GL11C.GL_NONE);
        GL11C.glReadBuffer(GL11C.GL_NONE);
    }

    private static void enable(int capability, boolean enabled) {
        if (enabled) {
            GL11C.glEnable(capability);
        } else {
            GL11C.glDisable(capability);
        }
    }
}
