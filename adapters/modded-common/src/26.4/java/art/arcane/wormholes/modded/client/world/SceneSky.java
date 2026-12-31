package art.arcane.wormholes.modded.client.world;

import com.mojang.blaze3d.pipeline.RenderTarget;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SkyRenderer;

/** The sky of one scene. In this Minecraft version it is told its target for every draw. */
final class SceneSky {
    private SceneSky() {
    }

    static SkyRenderer create(Minecraft minecraft, RenderTarget target) {
        return new SkyRenderer(minecraft.getTextureManager(), minecraft.getAtlasManager());
    }

    static void fit(SkyRenderer sky, RenderTarget target) {
    }
}
