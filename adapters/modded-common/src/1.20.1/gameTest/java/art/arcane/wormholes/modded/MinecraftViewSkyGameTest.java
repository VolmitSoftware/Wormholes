package art.arcane.wormholes.modded;

import art.arcane.optics.frame.OpticTransform;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.stream.EnvironmentState;
import art.arcane.wormholes.modded.clientview.MinecraftPortalEnvironment;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

/** The sky and fog a view is given match what the game shows standing in the destination. */
public final class MinecraftViewSkyGameTest {
    private static final Vec3d EYE = new Vec3d(0.5D, 70.0D, 0.5D);

    private MinecraftViewSkyGameTest() {
    }

    public static void run(GameTestHelper helper) {
        ServerLevel nether = helper.getLevel().getServer().getLevel(Level.NETHER);
        ServerLevel end = helper.getLevel().getServer().getLevel(Level.END);
        helper.assertTrue(nether != null && end != null, "The Nether and the End are not loaded");
        EnvironmentState.Color netherSky = capture(nether).sky().color();
        helper.assertTrue(netherSky.red() == 0.0F && netherSky.green() == 0.0F && netherSky.blue() == 0.0F,
            "The Nether's sky is lit although its fixed time is midnight: " + netherSky);
        int endFog = end.getBiome(BlockPos.containing(EYE.x(), EYE.y(), EYE.z())).value().getFogColor();
        EnvironmentState.Color fog = capture(end).fog().color();
        helper.assertTrue(Math.abs(fog.red() - (endFog >> 16 & 0xFF) / 255.0F * 0.15F) < 1.0E-4F
                && Math.abs(fog.blue() - (endFog & 0xFF) / 255.0F * 0.15F) < 1.0E-4F,
            "End fog is not darkened as End effects darken it: " + fog);
        helper.assertTrue(capture(end).clouds().color().alpha() == 0.0F, "The End has clouds");
        helper.succeed();
    }

    private static EnvironmentState capture(ServerLevel level) {
        return MinecraftPortalEnvironment.capture(level, EYE, OpticTransform.IDENTITY, false);
    }
}
