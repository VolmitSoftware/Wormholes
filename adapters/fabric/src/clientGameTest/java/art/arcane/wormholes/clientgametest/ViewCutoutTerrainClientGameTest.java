package art.arcane.wormholes.clientgametest;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

/**
 * ViewCutout's judgment for translucent terrain in front of the apertures: glass panes, glass, stained glass and water.
 * Run by name: gametest.py ViewCutoutTerrain.
 */
public final class ViewCutoutTerrainClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        ViewCutoutClientGameTest.run(context, ViewCutoutClientGameTest.TERRAIN, false, "WORMHOLES_VIEW_CUTOUT_TERRAIN_PASS");
    }
}
