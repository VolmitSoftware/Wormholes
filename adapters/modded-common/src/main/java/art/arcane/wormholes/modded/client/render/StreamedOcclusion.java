package art.arcane.wormholes.modded.client.render;

import art.arcane.optics.occlusion.ApertureOcclusion;
import art.arcane.wormholes.modded.client.ClientMeshSections;
import art.arcane.wormholes.modded.client.ClientRenderAccess;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.RenderShape;

import java.util.function.LongUnaryOperator;

/** Only use opaque blocks from the exact section revision submitted by the parent. */
final class StreamedOcclusion implements ApertureOcclusion.Opaque {
    private final ClientMeshSections.View terrain;
    private final LongUnaryOperator drawnRevision;
    private long key;
    private ClientMeshSections.Section section;
    private boolean sampled;

    StreamedOcclusion(ClientMeshSections.View terrain, LongUnaryOperator drawnRevision) {
        this.terrain = terrain;
        this.drawnRevision = drawnRevision;
    }

    @Override
    public boolean fullCube(int x, int y, int z) {
        if (!terrain.bounds().contains(x, y, z)) return false;
        long next = SectionPos.asLong(x >> 4, y >> 4, z >> 4);
        if (!sampled || key != next) {
            sampled = true;
            key = next;
            section = terrain.section(key);
            if (section != null && (section.empty() || section.revision() != drawnRevision.applyAsLong(key))) {
                section = null;
            }
        }
        if (section == null) return false;
        var state = section.state(((y & 15) << 8) | ((z & 15) << 4) | (x & 15));
        // Legacy renderers ask for a world to resolve dynamic shapes. Never consult the home world here.
        return !state.isAir() && state.getRenderShape() == RenderShape.MODEL && !state.getBlock().hasDynamicShape()
            && ClientRenderAccess.solidRender(state, EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
    }
}
