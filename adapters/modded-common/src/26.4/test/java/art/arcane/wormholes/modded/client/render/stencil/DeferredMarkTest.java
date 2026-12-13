package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.wormholes.modded.MinecraftTestBase;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class DeferredMarkTest extends MinecraftTestBase {
    @Test
    public void deferredMarkWritesDepthOnlyWhereTheAperturePasses() {
        for (boolean shaped : new boolean[]{false, true}) {
            var mask = StencilPipelines.mask(shaped);
            var mark = StencilPipelines.mark(shaped);
            assertEquals(mask.getDepthStencilState().depthTest(), mark.getDepthStencilState().depthTest());
            assertEquals(mask.getShaders(), mark.getShaders());
            assertTrue(mark.getDepthStencilState().writeDepth());
            assertTrue(StencilPipelines.ALL.contains(mark));
        }
    }
}
