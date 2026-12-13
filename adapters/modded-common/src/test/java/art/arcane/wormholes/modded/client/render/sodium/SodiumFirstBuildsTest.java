package art.arcane.wormholes.modded.client.render.sodium;

import net.caffeinemc.mods.sodium.client.render.chunk.ChunkUpdateTypes;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class SodiumFirstBuildsTest {
    @Test
    public void aFirstBuildAtTheFarEdgeIsQueuedBeforeARebuildBesideTheCameraInTheFrustum() {
        float farFirstBuild = SodiumFirstBuilds.priority(sodium(0.0F, 512.0F, false, 0.0F), ChunkUpdateTypes.INITIAL_BUILD);
        float nearRebuild = SodiumFirstBuilds.priority(sodium(1.0F, 8.0F, true, 0.0F), ChunkUpdateTypes.REBUILD);
        float nearSort = SodiumFirstBuilds.priority(sodium(2.0F, 8.0F, true, 0.0F), ChunkUpdateTypes.SORT | ChunkUpdateTypes.IMPORTANT);
        assertTrue(farFirstBuild < nearRebuild);
        assertTrue(farFirstBuild < nearSort);
    }

    @Test
    public void firstBuildsKeepSodiumsOwnOrderAmongThemselves() {
        float near = sodium(0.0F, 16.0F, false, 0.0F);
        float far = sodium(0.0F, 300.0F, true, 0.0F);
        assertEquals(near, SodiumFirstBuilds.priority(near, ChunkUpdateTypes.INITIAL_BUILD), 0.0F);
        assertEquals(far, SodiumFirstBuilds.priority(far, ChunkUpdateTypes.INITIAL_BUILD | ChunkUpdateTypes.SORT), 0.0F);
    }

    @Test
    public void aRebuildThatHasWaitedLongEnoughOvertakesNewFirstBuilds() {
        float waiting = SodiumFirstBuilds.priority(sodium(1.0F, 8.0F, true, 120.0F), ChunkUpdateTypes.REBUILD);
        float fresh = SodiumFirstBuilds.priority(sodium(0.0F, 512.0F, false, 0.0F), ChunkUpdateTypes.INITIAL_BUILD);
        assertTrue(waiting < fresh);
    }

    /** Sodium's TaskCollectingTree priority for a 32-chunk build distance: type, distance terms, frustum bias, waiting time. */
    private static float sodium(float type, float distance, boolean inFrustum, float waitedSeconds) {
        float build = 512.0F;
        return type + distance * (3.0F / build) + Math.max(distance, 50.0F) * 0.012F + waitedSeconds * 1.0E9F * -2.0E-10F
            + (inFrustum ? -3.0F : 0.0F);
    }
}
