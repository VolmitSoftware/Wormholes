package art.arcane.wormholes.modded.client.render;

import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Objects;

/**
 * Turns one block into the quads the client's own block renderer draws for it, including whatever model mods hook that
 * renderer (connected textures, full grass). Each loader installs the implementation its renderer offers from its client
 * entry point; the view mesher reads it on its worker threads.
 */
public interface PortalBlockTesselator {
    /** A renderer for one worker thread, created on that thread; a session is not thread safe. */
    Session session(boolean ambientOcclusion, boolean cull, BlockColors colors);

    static void install(PortalBlockTesselator tesselator) {
        Installed.current = Objects.requireNonNull(tesselator, "tesselator");
    }

    static PortalBlockTesselator installed() {
        PortalBlockTesselator tesselator = Installed.current;
        if (tesselator == null) {
            throw new IllegalStateException("No block tesselator installed by the loader's client entry point");
        }
        return tesselator;
    }

    interface Session {
        /**
         * Emits the block's finished quads to {@code output}: positions offset by {@code x, y, z}, tint, directional shade
         * and ambient occlusion applied to the colours, packed light coordinates and the chunk layer each quad draws in.
         * The quad handed to {@code output} is reused for the next one.
         */
        void tesselate(PortalQuad.Sink output, float x, float y, float z, BlockAndTintGetter level, BlockPos position, BlockState state,
                       BlockStateModel model, long seed);
    }

    final class Installed {
        private static volatile PortalBlockTesselator current;

        private Installed() {
        }
    }
}
