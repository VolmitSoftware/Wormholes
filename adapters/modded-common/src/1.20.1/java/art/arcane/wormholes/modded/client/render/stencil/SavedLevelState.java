package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.wormholes.modded.mixin.client.PortalFogRendererAccess;
import art.arcane.wormholes.modded.mixin.client.PortalGameRendererAccess;
import art.arcane.wormholes.modded.mixin.client.PortalLevelRendererAccess;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.shaders.FogShape;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexSorting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.PostChain;
import net.minecraft.client.renderer.culling.Frustum;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

/** What a level renderer works with, taken before a layer borrows the renderer and put back after it. */
final class SavedLevelState {
    private final GameRenderer game = Minecraft.getInstance().gameRenderer;
    private final PortalLevelRendererAccess renderer;
    private final LightTexture light = game.lightTexture();
    private final boolean panoramic = game.isPanoramicMode();
    private final PostChain transparency;
    private final RenderTarget translucent;
    private final RenderTarget itemEntities;
    private final RenderTarget particles;
    private final RenderTarget weather;
    private final RenderTarget clouds;
    private final Frustum culling;
    private final Frustum captured;
    private final boolean capture;
    private final Matrix4f projection = new Matrix4f(RenderSystem.getProjectionMatrix());
    private final VertexSorting sorting = RenderSystem.getVertexSorting();
    private final Matrix3f inverseRotation = new Matrix3f(RenderSystem.getInverseViewRotationMatrix());
    private final float fogStart = RenderSystem.getShaderFogStart();
    private final float fogEnd = RenderSystem.getShaderFogEnd();
    private final float[] fogColor = RenderSystem.getShaderFogColor().clone();
    private final FogShape fogShape = RenderSystem.getShaderFogShape();
    private final float red = PortalFogRendererAccess.wormholes$red();
    private final float green = PortalFogRendererAccess.wormholes$green();
    private final float blue = PortalFogRendererAccess.wormholes$blue();
    private final int targetBiome = PortalFogRendererAccess.wormholes$targetBiome();
    private final int previousBiome = PortalFogRendererAccess.wormholes$previousBiome();
    private final long biomeChanged = PortalFogRendererAccess.wormholes$biomeChanged();

    private SavedLevelState(LevelRenderer renderer) {
        this.renderer = (PortalLevelRendererAccess) renderer;
        transparency = this.renderer.wormholes$transparencyChain();
        translucent = this.renderer.wormholes$translucentTarget();
        itemEntities = this.renderer.wormholes$itemEntityTarget();
        particles = this.renderer.wormholes$particlesTarget();
        weather = this.renderer.wormholes$weatherTarget();
        clouds = this.renderer.wormholes$cloudsTarget();
        culling = this.renderer.wormholes$cullingFrustum();
        captured = this.renderer.wormholes$capturedFrustum();
        capture = this.renderer.wormholes$captureFrustum();
    }

    static SavedLevelState capture(LevelRenderer renderer) {
        return new SavedLevelState(renderer);
    }

    void lend(LightTexture light, Frustum frustum, Matrix4f projection, Matrix3f inverseRotation) {
        ((PortalGameRendererAccess) game).wormholes$lightTexture(light);
        // Fabulous graphics and entity outlines draw into targets the outer view is still filling. A panorama uses neither.
        game.setPanoramicMode(true);
        targets(null, null, null, null, null, null);
        frustums(frustum, null, false);
        RenderSystem.setProjectionMatrix(projection, VertexSorting.DISTANCE_TO_ORIGIN);
        RenderSystem.setInverseViewRotationMatrix(inverseRotation);
    }

    void restore() {
        RenderSystem.setInverseViewRotationMatrix(inverseRotation);
        RenderSystem.setProjectionMatrix(projection, sorting);
        frustums(culling, captured, capture);
        targets(transparency, translucent, itemEntities, particles, weather, clouds);
        game.setPanoramicMode(panoramic);
        ((PortalGameRendererAccess) game).wormholes$lightTexture(light);
        restoreFog();
    }

    private void restoreFog() {
        RenderSystem.setShaderFogStart(fogStart);
        RenderSystem.setShaderFogEnd(fogEnd);
        RenderSystem.setShaderFogColor(fogColor[0], fogColor[1], fogColor[2], fogColor[3]);
        RenderSystem.setShaderFogShape(fogShape);
        PortalFogRendererAccess.wormholes$red(red);
        PortalFogRendererAccess.wormholes$green(green);
        PortalFogRendererAccess.wormholes$blue(blue);
        PortalFogRendererAccess.wormholes$targetBiome(targetBiome);
        PortalFogRendererAccess.wormholes$previousBiome(previousBiome);
        PortalFogRendererAccess.wormholes$biomeChanged(biomeChanged);
        RenderSystem.clearColor(red, green, blue, 0.0F);
    }

    private void targets(PostChain transparency, RenderTarget translucent, RenderTarget itemEntities, RenderTarget particles,
                         RenderTarget weather, RenderTarget clouds) {
        renderer.wormholes$transparencyChain(transparency);
        renderer.wormholes$translucentTarget(translucent);
        renderer.wormholes$itemEntityTarget(itemEntities);
        renderer.wormholes$particlesTarget(particles);
        renderer.wormholes$weatherTarget(weather);
        renderer.wormholes$cloudsTarget(clouds);
    }

    private void frustums(Frustum culling, Frustum captured, boolean capture) {
        renderer.wormholes$cullingFrustum(culling);
        renderer.wormholes$capturedFrustum(captured);
        renderer.wormholes$captureFrustum(capture);
    }
}
