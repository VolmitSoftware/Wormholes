package art.arcane.wormholes.render.clientview;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.bukkit.Bukkit;
import org.bukkit.block.data.BlockData;

import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.viaversion.viaversion.api.Via;
import com.viaversion.viaversion.api.data.MappingData;
import com.viaversion.viaversion.api.protocol.ProtocolPathEntry;
import com.viaversion.viaversion.api.protocol.version.ProtocolVersion;

import art.arcane.optics.stream.SessionPalette;
import io.github.retrooper.packetevents.util.SpigotConversionUtil;

final class ClientStateTranslator {
    private static final String VIA_PLUGIN = "ViaVersion";

    private ClientStateTranslator() {
    }

    static String translate(UUID player, String state) {
        if (Bukkit.getPluginManager().getPlugin(VIA_PLUGIN) == null) {
            return state;
        }
        try {
            return ViaStates.translate(player, state);
        } catch (RuntimeException | LinkageError failure) {
            return state;
        }
    }

    private static final class ViaStates {
        private static final Map<ProtocolVersion, Map<String, String>> TRANSLATED = new ConcurrentHashMap<ProtocolVersion, Map<String, String>>();

        private static String translate(UUID player, String state) {
            ProtocolVersion client = Via.getAPI().getPlayerProtocolVersion(player);
            ProtocolVersion server = Via.getAPI().getServerVersion().highestSupportedProtocolVersion();
            if (client == null || !client.isKnown() || client.equals(server)) {
                return state;
            }
            Map<String, String> states = TRANSLATED.computeIfAbsent(client, version -> new ConcurrentHashMap<String, String>());
            String known = states.get(state);
            if (known != null) {
                return known;
            }
            String translated = map(client, server, state);
            states.put(state, translated);
            return translated;
        }

        private static String map(ProtocolVersion client, ProtocolVersion server, String state) {
            List<ProtocolPathEntry> path = Via.getManager().getProtocolManager().getProtocolPath(client, server);
            ClientVersion clientVersion = ClientVersion.getById(client.getVersion());
            if (path == null || clientVersion == null || !clientVersion.isRelease()) {
                return state;
            }
            BlockData data = Bukkit.createBlockData(state);
            int id = SpigotConversionUtil.fromBukkitBlockData(data).getGlobalId();
            for (int hop = path.size() - 1; hop >= 0; hop--) {
                MappingData mappings = path.get(hop).protocol().getMappingData();
                if (mappings == null) {
                    continue;
                }
                id = mappings.getNewBlockStateId(id);
                if (id < 0) {
                    return SessionPalette.AIR;
                }
            }
            return WrappedBlockState.getByGlobalId(clientVersion, id, false).toString();
        }
    }
}
