package art.arcane.wormholes.modded.client;

import art.arcane.wormholes.modded.mixin.client.ArrivalLevelAccess;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Advance the next destination's queued light before its meshes are selected for this frame. */
final class ResidentLighting {
    private static final Logger LOGGER = LoggerFactory.getLogger("Wormholes");

    private ResidentLighting() {}

    static void prepare(ResidentLevels residents, ClientLevel level) {
        if (residents.routing() || level == residents.activeLevel() || level == residents.crossingSource()
            || Minecraft.getInstance().getConnection() == null) {
            return;
        }
        var engine = level.getChunkSource().getLightEngine();
        if (((ArrivalLevelAccess) level).wormholes$pendingLight().isEmpty() && !engine.hasLightWork()) {
            return;
        }
        // Vanilla's queued packet callbacks read the listener's current level when they run.
        // Make one normal poll, leaving any remaining work for the next frame or tick.
        residents.withLevel(level, () -> {
            try {
                level.pollLightUpdates();
                engine.runLightUpdates();
            } catch (RuntimeException failure) {
                LOGGER.warn("Unable to update lighting in resident level {}", level.dimension(), failure);
            }
        });
    }
}
