package art.arcane.wormholes.clientgametest;

import art.arcane.wormholes.clientgametest.mixin.ParticlePositionTap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Particles the player's engine and each view's engine take, and the animate samples that emit them, over a window the test
 * opens with {@link #start()}. Render thread only.
 */
public final class ParticleEmissions {
    /** Emissions kept per window; a window that reaches it stops recording rather than growing. */
    private static final int CAPACITY = 1 << 18;

    /** One particle an engine took: {@code engine} is 0 for the player's engine and 1, 2, ... for view engines in order of first use. */
    public record Emission(int engine, String type, double x, double y, double z) {
        public boolean view() {
            return engine > 0;
        }
    }

    private static final List<Emission> EMISSIONS = new ArrayList<>();
    private static final Map<ParticleEngine, Integer> ENGINES = new IdentityHashMap<>();
    /** Read by the taps before anything else, so outside a window they cost one field read; written only by start and stop. */
    public static boolean recording;
    private static long viewSamples;
    private static long levelSamples;

    private ParticleEmissions() {
    }

    public static void start() {
        EMISSIONS.clear();
        ENGINES.clear();
        viewSamples = 0L;
        levelSamples = 0L;
        recording = true;
    }

    public static void stop() {
        recording = false;
    }

    public static void added(ParticleEngine engine, Particle particle) {
        if (EMISSIONS.size() >= CAPACITY) {
            return;
        }
        int index = engine == Minecraft.getInstance().particleEngine ? 0 : ENGINES.computeIfAbsent(engine, key -> ENGINES.size() + 1);
        ParticlePositionTap position = (ParticlePositionTap) particle;
        EMISSIONS.add(new Emission(index, particle.getClass().getSimpleName(), position.wormholesTest$x(), position.wormholesTest$y(),
            position.wormholesTest$z()));
    }

    public static void sampled(boolean view) {
        if (view) {
            viewSamples++;
        } else {
            levelSamples++;
        }
    }

    /** Emissions of particle classes whose simple name contains {@code type}, by view engines or the player's, inside {@code region} when not null. */
    public static long count(boolean view, String type, AABB region) {
        long count = 0L;
        for (Emission emission : EMISSIONS) {
            if (emission.view() == view && emission.type().contains(type)
                && (region == null || region.contains(emission.x(), emission.y(), emission.z()))) {
                count++;
            }
        }
        return count;
    }

    public static List<Emission> emissions() {
        return List.copyOf(EMISSIONS);
    }

    /** Distinct view engines that took a particle in the window. */
    public static int viewEngines() {
        return ENGINES.size();
    }

    /** Animate samples taken inside a view's destination scope. */
    public static long viewSamples() {
        return viewSamples;
    }

    /** Animate samples the player's level took for itself. */
    public static long levelSamples() {
        return levelSamples;
    }
}
