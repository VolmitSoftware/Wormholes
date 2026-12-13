package art.arcane.wormholes.modded.client.render.iris;

import art.arcane.optics.stream.EnvironmentState;
import com.mojang.blaze3d.systems.RenderSystem;
import net.caffeinemc.mods.sodium.client.util.FogParameters;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.EndFlashState;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.phys.Vec3;

/**
 * The world a pack view frame shows. While a scope is open, the shader pack's world uniforms (weather, clock, biome,
 * dimension, fog, eye) are read from the view's destination instead of the camera's level. Render thread only.
 */
public final class IrisDestinationWorld {
    private static final int DAY_TICKS = 24000;
    private static final double CAVE_EYE_HEIGHT = 5.0D;
    private static Destination current;

    private IrisDestinationWorld() {
    }

    public static Scope open(EnvironmentState environment, Vec3 eye, FogData fog) {
        RenderSystem.assertOnRenderThread();
        ClientLevel level = Minecraft.getInstance().level;
        EnvironmentState.World world = environment.world();
        ResourceKey<Level> dimension = ResourceKey.create(Registries.DIMENSION, Identifier.parse(world.dimensionKey()));
        Holder<Biome> biome = level.registryAccess().lookupOrThrow(Registries.BIOME)
            .getOrThrow(ResourceKey.create(Registries.BIOME, Identifier.parse(world.biomeKey())));
        FogParameters fogParameters = new FogParameters(fog.color.x, fog.color.y, fog.color.z, fog.color.w, fog.environmentalStart,
            fog.environmentalEnd, fog.renderDistanceStart, fog.renderDistanceEnd);
        Destination enclosing = current;
        current = new Destination(environment, dimension, biome, eye, BlockPos.containing(eye), fogParameters, endFlash(environment),
            level.dimension() == dimension);
        return new Scope(enclosing);
    }

    /** The destination's End flashes, which follow from its game time alone; null in a dimension without them. */
    private static EndFlashState endFlash(EnvironmentState environment) {
        if (!environment.dimension().endFlashes()) {
            return null;
        }
        EndFlashState flash = new EndFlashState();
        flash.tick(environment.gameTime() - 1L);
        flash.tick(environment.gameTime());
        return flash;
    }

    /** The open destination, or null outside a pack view frame. */
    public static Destination current() {
        return current;
    }

    public static final class Scope implements AutoCloseable {
        private final Destination enclosing;

        private Scope(Destination enclosing) {
            this.enclosing = enclosing;
        }

        @Override
        public void close() {
            current = enclosing;
        }
    }

    /**
     * @param sameLevel whether the destination is the camera's own level, whose level-only state (End flashes, lightning)
     *                  then belongs to the view too
     */
    public record Destination(EnvironmentState environment, ResourceKey<Level> dimension, Holder<Biome> biome, Vec3 eye, BlockPos eyeBlock,
                              FogParameters fog, EndFlashState endFlash, boolean sameLevel) {
        public float rain() {
            return Math.clamp(environment.sky().rain(), 0.0F, 1.0F);
        }

        public float thunder() {
            return Math.clamp(environment.sky().thunder(), 0.0F, 1.0F);
        }

        /** Iris's {@code worldTime}: the Nether and the End keep their clock's time of day even with a fixed time. */
        public int worldTime() {
            if (dimension == Level.NETHER || dimension == Level.END) {
                return (int) (environment.world().clockTime() % DAY_TICKS);
            }
            return dayTime();
        }

        /** The time of day as the level reports it: zero in a dimension with a fixed time. */
        public int dayTime() {
            return environment.world().hasFixedTime() ? 0 : (int) (environment.world().clockTime() % DAY_TICKS);
        }

        public int worldDay() {
            return (int) (environment.world().clockTime() / DAY_TICKS);
        }

        public int seaLevel() {
            return environment.world().seaLevel();
        }

        public float eyeSkyBrightness() {
            return environment.world().skyLight() * 16.0F;
        }

        public float eyeInCave() {
            return eye.y < CAVE_EYE_HEIGHT ? 1.0F - eyeSkyBrightness() / 240.0F : 0.0F;
        }

        public Biome.Precipitation precipitation() {
            return biome.value().getPrecipitationAt(eyeBlock, seaLevel());
        }
    }
}
