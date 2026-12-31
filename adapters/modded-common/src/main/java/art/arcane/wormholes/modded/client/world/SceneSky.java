package art.arcane.wormholes.modded.client.world;

import art.arcane.wormholes.modded.mixin.client.SceneSkyAccess;
import com.mojang.blaze3d.pipeline.RenderTarget;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SkyRenderer;

/** The sky of one scene, which draws into a fixed target in this Minecraft version. */
final class SceneSky {
    private SceneSky() {
    }

    static SkyRenderer create(Minecraft minecraft, RenderTarget target) {
        return new SkyRenderer(minecraft.getTextureManager(), minecraft.getAtlasManager(), target);
    }

    static void fit(SkyRenderer sky, RenderTarget target) {
        SceneSkyAccess access = (SceneSkyAccess) sky;
        if (access != null && access.wormholes$renderTarget() != target) {
            access.wormholes$renderTarget(target);
        }
    }
}
