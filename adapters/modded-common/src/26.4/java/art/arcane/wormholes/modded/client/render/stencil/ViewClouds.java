package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.wormholes.modded.mixin.client.SceneCloudAccess;
import art.arcane.wormholes.modded.mixin.client.SceneLevelRendererAccess;
import net.minecraft.client.renderer.CloudRenderer;
import net.minecraft.client.renderer.LevelRenderer;

import java.util.ArrayList;
import java.util.List;

/**
 * A cloud renderer for every view of a frame. One renderer moves on to its next buffer whenever the camera cell changes, so
 * two views would write over the clouds of a view that waits to be submitted.
 */
final class ViewClouds {
    private final List<CloudRenderer> clouds = new ArrayList<>();
    private int used;

    void beginFrame() {
        used = 0;
    }

    /** Runs {@code draw} while {@code renderer} draws the clouds of its level with buffers of their own. */
    void lend(LevelRenderer renderer, Runnable draw) {
        SceneLevelRendererAccess access = (SceneLevelRendererAccess) renderer;
        CloudRenderer previous = renderer.cloudRenderer();
        CloudRenderer own = next(previous);
        access.wormholes$cloudRenderer(own);
        try {
            draw.run();
        } finally {
            access.wormholes$cloudRenderer(previous);
            own.endFrame();
        }
    }

    void close() {
        for (CloudRenderer own : clouds) {
            own.close();
        }
        clouds.clear();
        used = 0;
    }

    private CloudRenderer next(CloudRenderer source) {
        if (used == clouds.size()) {
            clouds.add(new CloudRenderer());
        }
        CloudRenderer own = clouds.get(used++);
        SceneCloudAccess access = (SceneCloudAccess) own;
        CloudRenderer.TextureData texture = ((SceneCloudAccess) source).wormholes$texture();
        if (access.wormholes$texture() != texture) {
            access.wormholes$texture(texture);
            own.markForRebuild();
        }
        return own;
    }
}
