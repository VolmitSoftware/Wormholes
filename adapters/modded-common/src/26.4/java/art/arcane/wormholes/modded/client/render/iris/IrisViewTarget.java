package art.arcane.wormholes.modded.client.render.iris;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import net.irisshaders.iris.targets.Blaze3dRenderTargetExt;

/** Iris caches the main attachments by version alone. Give each replacement a distinct version outside the main target's sequence. */
public final class IrisViewTarget extends TextureTarget implements Blaze3dRenderTargetExt {
    private static int nextVersion = -1;
    private final int version = --nextVersion;

    public static TextureTarget create(RenderTarget main, int width, int height) {
        return new IrisViewTarget(main, width, height);
    }

    private IrisViewTarget(RenderTarget main, int width, int height) {
        super("Wormholes shaded view", width, height, main.getColorTexture().getFormat(), main.getDepthTexture().getFormat());
    }

    @Override
    public int iris$getDepthBufferVersion() {
        return version;
    }

    @Override
    public int iris$getColorBufferVersion() {
        return version;
    }
}
