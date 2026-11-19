package art.arcane.wormholes.modded.mixin.client;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.vertex.BufferBuilder;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.PostChain;
import net.minecraft.client.renderer.RenderBuffers;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Renderer state a portal layer swaps around its {@code renderLevel} re-entry, and the cloud builder views share. */
@Mixin(LevelRenderer.class)
public interface PortalLevelRendererAccess {
    @Accessor("level")
    ClientLevel wormholes$level();

    @Accessor("renderBuffers")
    RenderBuffers wormholes$renderBuffers();

    @Accessor("cullingFrustum")
    Frustum wormholes$cullingFrustum();

    @Accessor("cullingFrustum")
    void wormholes$cullingFrustum(Frustum frustum);

    @Accessor("capturedFrustum")
    Frustum wormholes$capturedFrustum();

    @Accessor("capturedFrustum")
    void wormholes$capturedFrustum(Frustum frustum);

    @Accessor("captureFrustum")
    boolean wormholes$captureFrustum();

    @Accessor("captureFrustum")
    void wormholes$captureFrustum(boolean capture);

    @Accessor("transparencyChain")
    PostChain wormholes$transparencyChain();

    @Accessor("transparencyChain")
    void wormholes$transparencyChain(PostChain chain);

    @Accessor("translucentTarget")
    RenderTarget wormholes$translucentTarget();

    @Accessor("translucentTarget")
    void wormholes$translucentTarget(RenderTarget target);

    @Accessor("itemEntityTarget")
    RenderTarget wormholes$itemEntityTarget();

    @Accessor("itemEntityTarget")
    void wormholes$itemEntityTarget(RenderTarget target);

    @Accessor("particlesTarget")
    RenderTarget wormholes$particlesTarget();

    @Accessor("particlesTarget")
    void wormholes$particlesTarget(RenderTarget target);

    @Accessor("weatherTarget")
    RenderTarget wormholes$weatherTarget();

    @Accessor("weatherTarget")
    void wormholes$weatherTarget(RenderTarget target);

    @Accessor("cloudsTarget")
    RenderTarget wormholes$cloudsTarget();

    @Accessor("cloudsTarget")
    void wormholes$cloudsTarget(RenderTarget target);

    @Accessor("ticks")
    int wormholes$ticks();

    @Accessor("prevCloudsType")
    CloudStatus wormholes$cloudStatus();

    @Accessor("prevCloudsType")
    void wormholes$cloudStatus(CloudStatus status);

    /** Builds the cloud mesh around a cloud-space position, fancy or flat by {@link #wormholes$cloudStatus()}. */
    @Invoker("buildClouds")
    BufferBuilder.RenderedBuffer wormholes$buildClouds(BufferBuilder builder, double x, double y, double z, Vec3 color);
}
