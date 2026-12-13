package art.arcane.wormholes.modded.client;

import net.minecraft.world.level.chunk.DataLayer;

import java.util.Arrays;

/**
 * Compares a light section the server sent with the one the client already holds, queued or applied. The client lights
 * block changes itself, so the server's light for them usually arrives equal to what the client has; such a section needs
 * no rebuild of the 27 render sections around it.
 */
public final class ReceivedLight {
    private ReceivedLight() {
    }

    public static boolean unchanged(DataLayer held, DataLayer received) {
        if (held == null) {
            return false;
        }
        if (held.isDefinitelyHomogenous()) {
            return filledWith(received, held.get(0, 0, 0));
        }
        if (received.isDefinitelyHomogenous()) {
            return filledWith(held, received.get(0, 0, 0));
        }
        return Arrays.equals(held.getData(), received.getData());
    }

    private static boolean filledWith(DataLayer layer, int level) {
        if (layer.isDefinitelyHomogenous()) {
            return layer.get(0, 0, 0) == level;
        }
        byte packed = (byte) (level | level << 4);
        byte[] data = layer.getData();
        for (int index = 0; index < data.length; index++) {
            if (data[index] != packed) {
                return false;
            }
        }
        return true;
    }
}
