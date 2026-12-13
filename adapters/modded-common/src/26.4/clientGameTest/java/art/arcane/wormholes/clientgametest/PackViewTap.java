package art.arcane.wormholes.clientgametest;

import art.arcane.wormholes.modded.client.render.ClientPortalRenderer;
import art.arcane.wormholes.modded.client.render.iris.IrisApertureClip;
import art.arcane.wormholes.modded.client.render.iris.IrisDimensionPipelines;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** Pack-shaded portal views through destination dimension pipelines, switched on from client tests. Render thread only. */
public final class PackViewTap {
    private PackViewTap() {
    }

    static boolean supported() {
        return true;
    }

    static void enable(boolean on) {
        ClientPortalRenderer.packViews(on);
    }

    static String diagnostics() {
        IrisDimensionPipelines.Diagnostics diagnostics = IrisDimensionPipelines.diagnostics();
        return "pipelines=" + diagnostics.pipelines() + " creations=" + diagnostics.creations() + " creationMs="
            + diagnostics.creationNanos() / 1_000_000L + " destructions=" + diagnostics.destructions()
            + " apertureClipped=" + IrisApertureClip.diagnostics().clippedPrograms()
            + " apertureUnclipped=" + IrisApertureClip.diagnostics().unclippedPrograms();
    }

    /** The prepared frame and the renderer's debug line, which carries the pack-view counts. */
    static String frame() {
        ClientPortalRenderer renderer = ClientPortalRenderer.instance();
        return "frame=" + renderer.nativeProof().preparedFrame() + " " + renderer.debugLine();
    }

    /** Magenta concrete, the wall {@link PresentedAperture#wall} recognises behind an aperture. */
    static BlockState wall() {
        return Blocks.CONCRETE.magenta().defaultBlockState();
    }
}
