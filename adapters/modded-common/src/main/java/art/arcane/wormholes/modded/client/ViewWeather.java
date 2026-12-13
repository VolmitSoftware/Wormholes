package art.arcane.wormholes.modded.client;

import art.arcane.optics.stream.BiomeVisual;
import art.arcane.optics.stream.SectionBiomes;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.attribute.AmbientParticle;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The weather one streamed view's destination has: its rain level, its motion-blocking surface and the precipitation of its
 * columns, read from the view's snapshot in destination coordinates, as the level answers them for its own loaded chunks.
 */
final class ViewWeather {
    private static final int UNKNOWN = Integer.MIN_VALUE;

    private final ClientMeshEntities entities;
    private final ClientLevel level;
    private final Long2IntOpenHashMap surfaces = new Long2IntOpenHashMap();
    private final Map<String, Biome> biomes = new HashMap<>();
    private final Map<String, List<AmbientParticle>> ambient = new HashMap<>();
    private final int[] display = new int[3];
    private final int[] below = new int[3];
    private long surfaceTick = Long.MIN_VALUE;
    private float rain;

    ViewWeather(ClientMeshEntities entities, ClientLevel level) {
        this.entities = entities;
        this.level = level;
        surfaces.defaultReturnValue(UNKNOWN);
    }

    float rain() {
        return rain;
    }

    void rain(float rain) {
        this.rain = rain;
    }

    /** One above the highest motion-blocking cell of native column (x, z), as the level's MOTION_BLOCKING heightmap; kept for one tick. */
    int surface(int x, int z) {
        long tick = level.getGameTime();
        if (tick != surfaceTick) {
            surfaces.clear();
            surfaceTick = tick;
        }
        long key = (long) x << 32 | z & 0xFFFFFFFFL;
        int surface = surfaces.get(key);
        if (surface == UNKNOWN) {
            surface = scan(x, z);
            surfaces.put(key, surface);
        }
        return surface;
    }

    /** What falls at {@code position}: nothing when the destination is dry there or the column is covered above it. */
    Biome.Precipitation precipitation(BlockPos position) {
        if (rain <= 0.2F || surface(position.getX(), position.getZ()) > position.getY()) {
            return Biome.Precipitation.NONE;
        }
        Biome biome = biome(position);
        return biome == null ? Biome.Precipitation.NONE : biome.getPrecipitationAt(position, level.getSeaLevel());
    }

    /**
     * Walks the column down from the top of the level. A native step maps to one display axis, so a column passing through a
     * display section the view does not hold skips to that section's far side.
     */
    private int scan(int x, int z) {
        int min = level.getMinY();
        int y = level.getMaxY();
        entities.displayCell(x, y, z, display);
        entities.displayCell(x, y - 1, z, below);
        int axis = below[0] != display[0] ? 0 : below[1] != display[1] ? 1 : 2;
        int step = below[axis] - display[axis];
        while (y >= min) {
            ClientMeshSections.Section section = entities.displaySection(x, y, z, display);
            if (section == null) {
                int local = display[axis] & 15;
                y -= step == -1 ? local + 1 : step == 1 ? 16 - local : 1;
                continue;
            }
            BlockState state = section.state((display[1] & 15) << 8 | (display[2] & 15) << 4 | display[0] & 15);
            if (Heightmap.Types.MOTION_BLOCKING.isOpaque().test(state)) {
                return y + 1;
            }
            y--;
        }
        return min;
    }

    /**
     * The ambient particles of the destination biome at native {@code position}. A biome the client registry knows carries
     * them; one known only by its streamed visuals has none.
     */
    List<AmbientParticle> ambientParticles(BlockPos position) {
        SectionBiomes sectionBiomes = sectionBiomes(position);
        if (sectionBiomes == null) {
            return List.of();
        }
        return ambient.computeIfAbsent(sectionBiomes.biome(SectionBiomes.cell(display[0] & 15, display[1] & 15, display[2] & 15)),
            key -> level.registryAccess().lookupOrThrow(Registries.BIOME).getOptional(Identifier.parse(key))
                .map(biome -> biome.getAttributes().applyModifier(EnvironmentAttributes.AMBIENT_PARTICLES,
                    EnvironmentAttributes.AMBIENT_PARTICLES.defaultValue()))
                .orElse(List.of()));
    }

    /** The streamed biomes of the section holding native {@code position}, with its display cell in {@link #display}; null when none. */
    private SectionBiomes sectionBiomes(BlockPos position) {
        ClientMeshSections.Section section = entities.displaySection(position.getX(), position.getY(), position.getZ(), display);
        if (section == null) {
            return null;
        }
        SectionBiomes sectionBiomes = section.biomes();
        int cell = SectionBiomes.cell(display[0] & 15, display[1] & 15, display[2] & 15);
        return cell < 0 || sectionBiomes.palette().isEmpty() ? null : sectionBiomes;
    }

    private Biome biome(BlockPos position) {
        SectionBiomes sectionBiomes = sectionBiomes(position);
        if (sectionBiomes == null) {
            return null;
        }
        String key = sectionBiomes.biome(SectionBiomes.cell(display[0] & 15, display[1] & 15, display[2] & 15));
        Biome biome = biomes.get(key);
        if (biome == null) {
            BiomeVisual visual = sectionBiomes.visuals().get(key);
            biome = visual != null ? ClientMeshWorld.biome(visual)
                : level.registryAccess().lookupOrThrow(Registries.BIOME).getOptional(Identifier.parse(key)).orElse(null);
            if (biome != null) {
                biomes.put(key, biome);
            }
        }
        return biome;
    }
}
