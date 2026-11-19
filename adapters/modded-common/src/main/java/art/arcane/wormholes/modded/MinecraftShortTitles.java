package art.arcane.wormholes.modded;

import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.server.level.ServerPlayer;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import java.util.function.LongSupplier;

public final class MinecraftShortTitles {
    static final int FADE_IN_TICKS = 5;
    // The client counts the label down in its own ticks while refreshes arrive in server ticks, so a short stay lets
    // every server stall fade the label out and pop it back. It stays up long and hide() fades it once refreshes stop.
    static final int STAY_TICKS = 40;
    static final int FADE_OUT_TICKS = 5;
    private static final long FRESH_LOOK_TICKS = 8L;
    private static final long EXPIRY_TICKS = 200L;

    private final LongSupplier ticks;
    private final Map<UUID, Map<UUID, Hold>> holds = new HashMap<>();
    private final Map<UUID, Shown> shown = new HashMap<>();

    public MinecraftShortTitles(LongSupplier ticks) {
        this.ticks = ticks;
    }

    public void send(ServerPlayer player, UUID portalId, String legacy) {
        long now = ticks.getAsLong();
        Map<UUID, Hold> portalHolds = holds.computeIfAbsent(portalId, ignored -> new HashMap<>());
        Hold hold = portalHolds.get(player.getUUID());
        boolean fresh = hold == null || now - hold.lastSentTick > FRESH_LOOK_TICKS;
        if (hold == null) {
            hold = new Hold();
            portalHolds.put(player.getUUID(), hold);
        }
        if (fresh) {
            hold.lookStartTick = now;
        }
        hold.lastSentTick = now;
        Shown label = shown.computeIfAbsent(player.getUUID(), ignored -> new Shown());
        label.player = player;
        label.lastSentTick = now;
        if (!fresh && now - hold.lookStartTick < FADE_IN_TICKS) {
            return;
        }
        player.connection.send(new ClientboundSetTitlesAnimationPacket(fresh ? FADE_IN_TICKS : 0, STAY_TICKS, FADE_OUT_TICKS));
        player.connection.send(new ClientboundSetSubtitleTextPacket(MinecraftLegacyText.component(legacy)));
        player.connection.send(new ClientboundSetTitleTextPacket(Component.empty()));
    }

    public void hide() {
        long now = ticks.getAsLong();
        Iterator<Shown> labels = shown.values().iterator();
        while (labels.hasNext()) {
            Shown label = labels.next();
            if (now - label.lastSentTick <= FRESH_LOOK_TICKS) {
                continue;
            }
            labels.remove();
            if (!label.player.hasDisconnected()) {
                label.player.connection.send(new ClientboundSetTitlesAnimationPacket(0, 0, FADE_OUT_TICKS));
            }
        }
    }

    public void expire() {
        long now = ticks.getAsLong();
        Iterator<Map<UUID, Hold>> portals = holds.values().iterator();
        while (portals.hasNext()) {
            Map<UUID, Hold> portalHolds = portals.next();
            portalHolds.values().removeIf(hold -> now - hold.lastSentTick > EXPIRY_TICKS);
            if (portalHolds.isEmpty()) {
                portals.remove();
            }
        }
    }

    public void clear() {
        holds.clear();
        shown.clear();
    }

    private static final class Shown {
        private ServerPlayer player;
        private long lastSentTick;
    }

    private static final class Hold {
        private long lookStartTick;
        private long lastSentTick;
    }
}
