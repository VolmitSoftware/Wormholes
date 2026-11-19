package art.arcane.wormholes.modded.client.render;

import art.arcane.optics.math.Vec3d;
import art.arcane.optics.stream.EnvironmentState;
import art.arcane.wormholes.modded.mixin.client.PortalLevelRendererAccess;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexBuffer;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/**
 * A view's clouds, placed and drifting as the game's own clouds are around the destination eye. Each view keeps its own
 * mesh, rebuilt by the game's cloud builder when the eye crosses a cloud cell, so the main clouds are never rebuilt for it.
 */
final class PortalCloudRenderer implements AutoCloseable {
    private static final ResourceLocation CLOUDS = new ResourceLocation("textures/environment/clouds.png");
    private VertexBuffer buffer;
    private int cellX;
    private int cellY;
    private int cellZ;
    private CloudStatus builtStatus;
    private Vec3 builtColor = Vec3.ZERO;

    void render(EnvironmentState.Clouds clouds, Vec3d eye, float partialTicks, Matrix4f view, Matrix4f projection, PortalSkyPass pass) {
        Minecraft minecraft = Minecraft.getInstance();
        CloudStatus status = minecraft.options.getCloudsType();
        if (status == CloudStatus.OFF || clouds.color().alpha() <= 0.0F || Float.isNaN(clouds.height())) {
            return;
        }
        PortalLevelRendererAccess renderer = (PortalLevelRendererAccess) minecraft.levelRenderer;
        double drift = (renderer.wormholes$ticks() + partialTicks) * 0.03F;
        double x = (eye.x() + drift) / 12.0D;
        double y = clouds.height() - eye.y() + 0.33F;
        double z = eye.z() / 12.0D + 0.33F;
        x -= Mth.floor(x / 2048.0D) * 2048;
        z -= Mth.floor(z / 2048.0D) * 2048;
        Vec3 color = new Vec3(clouds.color().red(), clouds.color().green(), clouds.color().blue());
        int cloudX = Mth.floor(x);
        int cloudY = Mth.floor(y / 4.0D);
        int cloudZ = Mth.floor(z);
        if (buffer == null || cloudX != cellX || cloudY != cellY || cloudZ != cellZ || status != builtStatus
            || builtColor.distanceToSqr(color) > 2.0E-4D) {
            build(renderer, status, x, y, z, color);
            cellX = cloudX;
            cellY = cloudY;
            cellZ = cloudZ;
        }
        PoseStack pose = new PoseStack();
        pose.last().pose().set(view);
        pose.scale(12.0F, 1.0F, 12.0F);
        pose.translate(-(float) (x - Mth.floor(x)), (float) (y / 4.0D - Mth.floor(y / 4.0D)) * 4.0F, -(float) (z - Mth.floor(z)));
        pass.stage(PortalSkyPass.Stage.CLOUDS);
        RenderSystem.disableCull();
        RenderSystem.enableBlend();
        RenderSystem.enableDepthTest();
        RenderSystem.blendFuncSeparate(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA,
            GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
        RenderSystem.depthMask(true);
        try {
            RenderSystem.setShader(GameRenderer::getPositionTexColorNormalShader);
            RenderSystem.setShaderTexture(0, CLOUDS);
            buffer.bind();
            // Fancy clouds lay down their depth first so only the nearest face of each cloud is blended in.
            for (int depthPass = status == CloudStatus.FANCY ? 0 : 1; depthPass < 2; depthPass++) {
                boolean colour = depthPass == 1;
                RenderSystem.colorMask(colour, colour, colour, colour);
                ShaderInstance shader = RenderSystem.getShader();
                buffer.drawWithShader(pose.last().pose(), projection, shader);
            }
            VertexBuffer.unbind();
        } finally {
            pass.stage(PortalSkyPass.Stage.NONE);
            RenderSystem.colorMask(true, true, true, true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
            RenderSystem.defaultBlendFunc();
        }
    }

    /** The game's builder reads the main renderer's last cloud mode, which is set to this view's for the build and put back. */
    private void build(PortalLevelRendererAccess renderer, CloudStatus status, double x, double y, double z, Vec3 color) {
        CloudStatus previous = renderer.wormholes$cloudStatus();
        BufferBuilder.RenderedBuffer mesh;
        renderer.wormholes$cloudStatus(status);
        try {
            mesh = renderer.wormholes$buildClouds(Tesselator.getInstance().getBuilder(), x, y, z, color);
        } finally {
            renderer.wormholes$cloudStatus(previous);
        }
        if (buffer == null) {
            buffer = new VertexBuffer(VertexBuffer.Usage.STATIC);
        }
        buffer.bind();
        buffer.upload(mesh);
        VertexBuffer.unbind();
        builtStatus = status;
        builtColor = color;
    }

    @Override
    public void close() {
        if (buffer != null) {
            buffer.close();
            buffer = null;
        }
    }
}
