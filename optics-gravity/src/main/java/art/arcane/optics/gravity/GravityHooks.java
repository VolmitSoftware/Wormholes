package art.arcane.optics.gravity;

import art.arcane.optics.crossing.GravityEase;
import art.arcane.optics.crossing.GravityFrame;
import art.arcane.optics.crossing.GravityLedger;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

/**
 * Entry points for the gravity mixins. Not for embedders.
 */
public final class GravityHooks {
    public static final GravityEase SETTLED = GravityEase.settled(GravityFrame.WORLD);

    private GravityHooks() {
    }

    public static String save(GravityLedger ledger) {
        return GravityPersistence.write(ledger);
    }

    public static void load(Entity entity, String encoded, int legacyPermutation) {
        GravityPersistence.load(entity, encoded, legacyPermutation);
    }

    public static void respawn(ServerPlayer player, ServerPlayer previous, boolean alive) {
        GravityOwner.respawn(player, previous, alive);
    }

    public static void tracking(Entity entity, ServerPlayer viewer) {
        GravitySync.tracking(entity, viewer);
    }

    public static void tick(ServerPlayer player) {
        GravitySync.tick(player);
    }

    public static boolean held(Entity entity) {
        return GravityOwner.held(entity);
    }

    public static void apply(Entity entity, GravityFrame from, GravityFrame to, int flags) {
        MinecraftGravity.apply(entity, from, to, flags);
    }
}
