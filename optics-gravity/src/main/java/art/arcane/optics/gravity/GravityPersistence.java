package art.arcane.optics.gravity;

import art.arcane.optics.crossing.GravityLedger;
import art.arcane.optics.frame.AxisPermutation;
import net.minecraft.world.entity.Entity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The saved ledger. Turns whose source namespace is not a loaded mod are dropped on load and the rest refolded.
 */
public final class GravityPersistence {
    public static final String KEY = "OpticsGravity";
    public static final String LEGACY_KEY = "wormholesGravity";
    static final String LEGACY_SOURCE = "wormholes:portal";
    private static final Logger LOGGER = LoggerFactory.getLogger("Optics Gravity");

    private GravityPersistence() {
    }

    public static String write(GravityLedger ledger) {
        return ledger.isEmpty() ? null : ledger.encode();
    }

    public static GravityLedger read(String encoded, int legacyPermutation) {
        GravityLedger ledger = GravityLedger.EMPTY;
        if (encoded != null && !encoded.isEmpty()) {
            try {
                ledger = GravityLedger.decode(encoded);
            } catch (IllegalArgumentException failure) {
                LOGGER.warn("Dropping unreadable gravity ledger {}", encoded, failure);
            }
        } else if (legacyPermutation >= 0 && legacyPermutation != AxisPermutation.IDENTITY.index()) {
            AxisPermutation rotation = AxisPermutation.ofIndex(legacyPermutation);
            if (!rotation.reflects()) {
                ledger = GravityLedger.EMPTY.turn(LEGACY_SOURCE, GravityLedger.WORLD, rotation);
            }
        }
        GravityPlatform platform = GravitySync.platform();
        return platform == null ? ledger : ledger.retain(source -> platform.modLoaded(source.substring(0, source.indexOf(':'))));
    }

    static void load(Entity entity, String encoded, int legacyPermutation) {
        GravityLedger ledger = read(encoded, legacyPermutation);
        if (entity instanceof GravityHolder holder && (!ledger.isEmpty() || !holder.opticsGravityLedger().isEmpty())) {
            GravityOwner.restore(entity, ledger, "load");
        }
    }
}
