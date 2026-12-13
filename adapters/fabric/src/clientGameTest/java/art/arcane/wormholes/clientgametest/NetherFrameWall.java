package art.arcane.wormholes.clientgametest;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;

import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;

/**
 * A magenta wall behind {@link NetherCrossingScene}'s lit frame, filling everything its aperture covers from in front of
 * it out to the retreat distances, so that on the presented frame any aperture pixel the view does not reach shows the
 * wall.
 */
final class NetherFrameWall {
    private static final int WALL_Z = -14;
    private static final int EDGE_PIXELS = 6;
    private static final int TIMEOUT_TICKS = 1200;
    /** Share of the aperture that may read as the wall: obsidian and the reveal at its rim. A lost view shows far more. */
    private static final double WALL_SHARE = 0.005D;
    /** Share of the aperture the wall must fill with no view; the floor and the frame's reveal take part of the rest. */
    private static final double COVERAGE = 0.35D;

    private NetherFrameWall() {
    }

    static void build(ServerLevel level) {
        BlockState wall = NetherCrossingScene.wallBlock();
        for (int x = -12; x <= 14; x++) {
            for (int y = 78; y <= 108; y++) {
                level.setBlockAndUpdate(new BlockPos(x, y, WALL_Z), wall);
            }
        }
    }

    /** Wall pixels inside the frame's aperture on the next presented frame; no samples when the aperture is off screen. */
    static PresentedAperture.Count presented(FabricSeamlessClient client) {
        return presented(client, null);
    }

    /** As {@link #presented(FabricSeamlessClient)}, also writing the presented frame to {@code image} when it is not null. */
    static PresentedAperture.Count presented(FabricSeamlessClient client, String image) {
        AtomicReference<FramebufferProbe> frame = new AtomicReference<>();
        AtomicReference<int[][]> outline = new AtomicReference<>();
        client.runOnClient(minecraft -> {
            BlockPos min = NetherCrossingScene.FRAME;
            outline.set(PresentedAperture.outline(minecraft, PresentedAperture.corners(min.getX(), min.getY(), min.getZ() + 0.5D, 2, 3)));
            if (image == null) {
                FramebufferProbe.capture(minecraft, frame::set);
            } else {
                Path file = minecraft.gameDirectory.toPath().resolve("screenshots").resolve("portal-view-lifetime").resolve(image + ".png");
                FramebufferProbe.capture(minecraft, file, frame::set);
            }
        });
        client.waitFor(minecraft -> frame.get() != null, TIMEOUT_TICKS);
        return PresentedAperture.count(frame.get(), outline.get(), EDGE_PIXELS, PresentedAperture::wall);
    }

    static boolean lost(PresentedAperture.Count count) {
        return count.exceeds(WALL_SHARE);
    }

    /** With no view, whether the wall fills enough of the aperture for {@link #lost} to see a missing view. */
    static boolean covers(PresentedAperture.Count count) {
        return count.samples() > 0 && count.exceeds(COVERAGE);
    }
}
