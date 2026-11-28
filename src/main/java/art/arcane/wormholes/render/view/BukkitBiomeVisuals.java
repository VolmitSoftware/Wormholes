package art.arcane.wormholes.render.view;

import art.arcane.optics.stream.BiomeVisual;
import art.arcane.volmlib.nativelib.NativeAdapters;
import art.arcane.volmlib.nativelib.terrain.NativeGenerationRegistry;
import art.arcane.wormholes.platform.WormholesPlatform;
import art.arcane.wormholes.render.BiomeVisuals;
import com.google.gson.JsonParser;
import org.bukkit.ChunkSnapshot;
import org.bukkit.block.Biome;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class BukkitBiomeVisuals {
    private static final Map<String, BiomeVisual> VISUALS = new ConcurrentHashMap<String, BiomeVisual>();

    private BukkitBiomeVisuals() {
    }

    public static Map<String, BiomeVisual> capture(ChunkSnapshot snapshot, int minimum, int maximum) {
        Map<String, BiomeVisual> captured = new HashMap<String, BiomeVisual>();
        Biome previous = null;
        for (int y = minimum & ~3; y <= maximum; y += 4) {
            for (int z = 0; z < 16; z += 4) {
                for (int x = 0; x < 16; x += 4) {
                    Biome biome = snapshot.getBiome(x, y, z);
                    if (biome == previous) {
                        continue;
                    }
                    previous = biome;
                    String key = WormholesPlatform.keyString(biome.getKey());
                    captured.computeIfAbsent(key, BukkitBiomeVisuals::capture);
                }
            }
        }
        return Map.copyOf(captured);
    }

    public static BiomeVisual capture(String key) {
        return VISUALS.computeIfAbsent(key, BukkitBiomeVisuals::read);
    }

    private static BiomeVisual read(String key) {
        NativeGenerationRegistry.Definition definition = NativeAdapters.require(NativeGenerationRegistry.class)
            .generatedDefinition("minecraft:worldgen/biome", key);
        if (definition.encoding() != NativeGenerationRegistry.Encoding.JSON) {
            throw new IllegalStateException("Destination biome has no visual definition: " + key);
        }
        return BiomeVisuals.read(JsonParser.parseString(definition.value()).getAsJsonObject());
    }
}
