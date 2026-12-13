package art.arcane.wormholes.modded.client.render.metal;

import art.arcane.optics.stream.EnvironmentState;
import art.arcane.wormholes.modded.client.render.StreamedShading;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.dimension.DimensionType;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

/**
 * Metal Shaders' frame and look for a dimension the camera is not in: one pair per destination dimension, built at most
 * once per frame and shared by every view into it. The frame starts from the camera's live frame (time, screen, light
 * settings) and takes the destination's sun, moon, stars, weather, fog and eye light from the view's environment; the
 * mod then computes the rest as it does for its own camera: its atmosphere, its dims module (the Nether's and the End's
 * light, fog medium and exposure, the overworld's aurora) and its look (grading, white balance, reference exposure).
 * Those keep smoothing state in static fields, so each destination keeps its own copy of that state, swapped in around
 * its build, and the camera's is put back after. The dims module reads the biome and clock from the client level; while
 * a destination builds, {@link MetalDestinationLevel} answers those reads with the destination's.
 */
final class MetalDimensionFrames {
    private static final Logger LOGGER = LoggerFactory.getLogger(MetalDimensionFrames.class);
    private static final String PACKAGE = "mcopt.metal.shade.";
    private static final String[] SWAPPED = {PACKAGE + "dims.ShadeDims", PACKAGE + "Look2", PACKAGE + "ShadeSky", PACKAGE + "ShadeLook"};
    private static final String AURORA = PACKAGE + "dims.ShadeAurora";
    private static final long SNAP_NANOS = 1_000_000_000L;
    private static final float MAX_STEP_SECONDS = 0.25f;
    private static final int DIMENSIONS = 3;
    private static final int CLOUD_SHADOW = 528 + 2 * Float.BYTES;

    private final MetalDestinationClouds clouds;
    private final Method homeFrame;
    private final Constructor<?> frameConstructor;
    private final Constructor<?> lookConstructor;
    private final Method updateAtmosphere;
    private final Method packFrame;
    private final Method updateLook;
    private final Method packLook;
    private final Method snapExposure;
    private final Method celestial;
    private final Method liveBoolean;
    private final float[] moonBrightness;
    private final List<Field> copied;
    private final Field cameraX;
    private final Field cameraY;
    private final Field cameraZ;
    private final Field dimension;
    private final Field sunDir;
    private final Field moonDir;
    private final Field moonPhase;
    private final Field starBrightness;
    private final Field dayTime;
    private final Field skyColor;
    private final Field rain;
    private final Field thunder;
    private final Field cloudShade;
    private final Field fogType;
    private final Field underwater;
    private final Field fogColor;
    private final Field fogEnvStart;
    private final Field fogEnvEnd;
    private final Field fogSkyEnd;
    private final Field fogCloudEnd;
    private final Field eyeSkyLight;
    private final Field shadowsEnabled;
    private final Field biomeDry;
    private final Field frameIndex;
    private final Method dimsUpdate;
    private final Method dimsPack;
    private final Method dimsVanillaFog;
    private final Method dimsNetherCull;
    private final Method dimsOn;
    private final Object skyState;
    private final List<Field> swapped;
    private final List<Field> aurora;
    private final int lookBytes;
    private final Destination[] destinations = new Destination[DIMENSIONS];
    private final double[] direction = new double[3];
    private boolean warnedBiome;

    /** One destination dimension's frame, look and the mod's static state as that destination last left it. */
    private static final class Destination {
        Object frame;
        Object look;
        Object[] state;
        long builtFrame = Long.MIN_VALUE;
        long builtNanos;
        final ByteBuffer frameBytes = ByteBuffer.allocateDirect(StreamedShading.FRAME_BYTES).order(ByteOrder.LITTLE_ENDIAN);
        final ByteBuffer lookBytes = ByteBuffer.allocateDirect(StreamedShading.LOOK_BYTES).order(ByteOrder.LITTLE_ENDIAN);
    }

    private MetalDimensionFrames(ClassLoader loader) throws ReflectiveOperationException {
        Class<?> shade = Class.forName(PACKAGE + "Shade", true, loader);
        Class<?> frameType = Class.forName(PACKAGE + "ShadeFrame", true, loader);
        Class<?> lookType = Class.forName(PACKAGE + "ShadeLook", true, loader);
        Class<?> updater = Class.forName(PACKAGE + "ShadeFrameUpdater", true, loader);
        clouds = MetalDestinationClouds.bind(loader, frameType);
        homeFrame = shade.getMethod("frame");
        celestial = shade.getMethod("celestial", double.class, double[].class);
        liveBoolean = Class.forName(PACKAGE + "Live", true, loader).getMethod("b", String.class, boolean.class);
        Field brightness = updater.getDeclaredField("MOON_BRIGHTNESS");
        brightness.setAccessible(true);
        moonBrightness = (float[]) brightness.get(null);
        frameConstructor = frameType.getConstructor();
        lookConstructor = lookType.getConstructor();
        updateAtmosphere = frameType.getMethod("updateAtmosphere", float.class, boolean.class);
        packFrame = frameType.getMethod("pack", ByteBuffer.class);
        updateLook = lookType.getMethod("update", frameType, int.class, float.class);
        packLook = lookType.getMethod("pack", ByteBuffer.class, frameType);
        snapExposure = lookType.getMethod("snapExposure");
        lookBytes = lookType.getField("SIZE").getInt(null);
        copied = new ArrayList<>();
        for (Field field : frameType.getFields()) {
            int modifiers = field.getModifiers();
            if (!Modifier.isStatic(modifiers) && !field.getName().equals("exposure") && !field.getName().equals("sky")) {
                copied.add(field);
            }
        }
        cameraX = frameType.getField("cameraX");
        cameraY = frameType.getField("cameraY");
        cameraZ = frameType.getField("cameraZ");
        dimension = frameType.getField("dimension");
        sunDir = frameType.getField("sunDir");
        moonDir = frameType.getField("moonDir");
        moonPhase = frameType.getField("moonPhase");
        starBrightness = frameType.getField("starBrightness");
        dayTime = frameType.getField("dayTime");
        skyColor = frameType.getField("skyColor");
        rain = frameType.getField("rain");
        thunder = frameType.getField("thunder");
        cloudShade = frameType.getField("cloudShade");
        fogType = frameType.getField("fogType");
        underwater = frameType.getField("underwater");
        fogColor = frameType.getField("fogColor");
        fogEnvStart = frameType.getField("fogEnvStart");
        fogEnvEnd = frameType.getField("fogEnvEnd");
        fogSkyEnd = frameType.getField("fogSkyEnd");
        fogCloudEnd = frameType.getField("fogCloudEnd");
        eyeSkyLight = frameType.getField("eyeSkyLight");
        shadowsEnabled = frameType.getField("shadowsEnabled");
        biomeDry = frameType.getField("biomeDry");
        frameIndex = frameType.getField("frameIndex");
        Method update = null;
        Method packDims = null;
        Class<?> dims = Class.forName(SWAPPED[0], true, loader);
        for (Method method : dims.getMethods()) {
            if (method.getName().equals("update") && method.getParameterCount() == 6 && method.getParameterTypes()[0] == frameType) {
                update = method;
            } else if (method.getName().equals("pack") && method.getParameterCount() == 3) {
                packDims = method;
            }
        }
        if (update == null || packDims == null) {
            throw new NoSuchMethodException("ShadeDims.update or ShadeDims.pack");
        }
        dimsUpdate = update;
        dimsPack = packDims;
        dimsVanillaFog = dims.getMethod("vanillaFog", float.class, float.class);
        dimsNetherCull = dims.getMethod("netherCull", float.class);
        dimsOn = dims.getMethod("on");
        skyState = update.getParameterTypes()[2].getDeclaredConstructor().newInstance();
        List<Field> state = new ArrayList<>();
        for (String name : SWAPPED) {
            state.addAll(staticState(Class.forName(name, true, loader)));
        }
        swapped = state;
        Field want = Class.forName(AURORA, true, loader).getDeclaredField("want");
        want.setAccessible(true);
        aurora = List.of(want);
    }

    static MetalDimensionFrames bind() throws ReflectiveOperationException {
        return new MetalDimensionFrames(MetalDimensionFrames.class.getClassLoader());
    }

    /** Metal Shaders' dimension code for a kind of sky: 0 overworld, 1 Nether (and any skyless dimension), 2 End. */
    static int dimension(DimensionType.Skybox skybox) {
        return skybox == DimensionType.Skybox.OVERWORLD ? 0 : skybox == DimensionType.Skybox.END ? 2 : 1;
    }

    /**
     * The packed frame (exactly {@link StreamedShading#FRAME_BYTES} bytes, position 0) for a destination dimension the
     * camera is not in, built from this environment and the view's camera the first time it is asked for in a frame and
     * the same buffer for every later view that frame.
     */
    ByteBuffer frame(int destination, EnvironmentState environment, double cameraX, double cameraY, double cameraZ) {
        Destination built = build(destination, environment, cameraX, cameraY, cameraZ);
        return built.frameBytes.duplicate().order(ByteOrder.LITTLE_ENDIAN).position(0).limit(StreamedShading.FRAME_BYTES);
    }

    /** The packed look ({@link StreamedShading#LOOK_BYTES} bytes, position 0) of the destination {@link #frame} last built. */
    ByteBuffer look(int destination) {
        Destination built = destinations[destination];
        if (built == null) {
            throw new IllegalStateException("No frame was built for dimension " + destination);
        }
        return built.lookBytes.duplicate().order(ByteOrder.LITTLE_ENDIAN).position(0).limit(StreamedShading.LOOK_BYTES);
    }

    ByteBuffer overworldClouds() {
        return clouds == null ? null : clouds.parameters();
    }

    private Destination build(int destination, EnvironmentState environment, double cameraX, double cameraY, double cameraZ) {
        try {
            Object home = homeFrame.invoke(null);
            long index = frameIndex.getInt(home);
            Destination built = destinations[destination];
            if (built == null) {
                built = new Destination();
                built.frame = frameConstructor.newInstance();
                built.look = lookConstructor.newInstance();
                destinations[destination] = built;
            } else if (built.builtFrame == index) {
                return built;
            }
            long now = System.nanoTime();
            boolean snap = built.state == null || now - built.builtNanos > SNAP_NANOS;
            float step = snap ? 0.0f : Math.min((now - built.builtNanos) / 1.0e9f, MAX_STEP_SECONDS);
            built.builtNanos = now;
            built.builtFrame = index;
            Object frame = built.frame;
            for (Field field : copied) {
                copy(field, home, frame);
            }
            this.cameraX.setDouble(frame, cameraX);
            this.cameraY.setDouble(frame, cameraY);
            this.cameraZ.setDouble(frame, cameraZ);
            int phase = environment(destination, environment, frame);
            Object[] homeState = save(swapped);
            Object[] homeAurora = save(aurora);
            ClientLevel level = Minecraft.getInstance().level;
            MetalDestinationLevel.enter(biome(level, environment), environment.world().clockTime());
            boolean asked;
            try {
                if (built.state != null) {
                    restore(swapped, built.state);
                }
                ownFog(destination, environment, frame);
                updateAtmosphere.invoke(frame, step, snap);
                if (snap) {
                    snapExposure.invoke(built.look);
                }
                dimsUpdate.invoke(null, frame, level, skyState, BlockPos.containing(cameraX, cameraY, cameraZ), step, snap);
                float shade = destination == 0 && clouds != null ? clouds.prepare(frame, environment, step, snap) : 0.0f;
                cloudShade.setFloat(frame, shade);
                updateLook.invoke(built.look, frame, phase, step);
                built.frameBytes.clear();
                packFrame.invoke(frame, built.frameBytes);
                built.lookBytes.clear();
                for (int offset = lookBytes; offset < StreamedShading.LOOK_BYTES; offset += Float.BYTES) {
                    built.lookBytes.putFloat(offset, 0.0f);
                }
                packLook.invoke(built.look, built.lookBytes, frame);
                dimsPack.invoke(null, built.lookBytes, built.frameBytes, frame);
                if (destination == 0) {
                    // ShadeLook.clouds0.z carries cloud shade. Leave .w off so water never samples the home dome.
                    built.lookBytes.putFloat(CLOUD_SHADOW, shade);
                }
                built.state = save(swapped);
            } finally {
                asked = MetalDestinationLevel.exit();
                restore(swapped, homeState);
                restore(aurora, homeAurora);
            }
            if (destination == 1 && !asked && level != null && !warnedBiome) {
                warnedBiome = true;
                LOGGER.warn("Metal Shaders' dims module did not ask for the Nether's biome; views into the Nether are lit as it chose");
            }
            return built;
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Metal Shaders could not light a view into another dimension", failure);
        }
    }

    /**
     * Writes what the view's environment says about the destination into its frame, where Metal Shaders' frame updater
     * reads the same from the camera's level and sky: dimension, sun, moon and stars (the overworld's from its own sun and
     * moon angles, unsmoothed), weather, fog and eye light. Returns the moon phase index the look takes.
     */
    private int environment(int destination, EnvironmentState environment, Object frame) throws ReflectiveOperationException {
        dimension.setInt(frame, destination);
        EnvironmentState.Sky sky = environment.sky();
        int phase = 0;
        if (destination == 0) {
            celestial.invoke(null, (double) sky.sunAngle(), direction);
            ((Vector3f) sunDir.get(frame)).set((float) direction[0], (float) direction[1], (float) direction[2]);
            celestial.invoke(null, (double) sky.moonAngle(), direction);
            ((Vector3f) moonDir.get(frame)).set((float) direction[0], (float) direction[1], (float) direction[2]);
            phase = (boolean) liveBoolean.invoke(null, "mcopt.shade.user.moonPhases", true) ? sky.moonPhase() : 0;
            moonPhase.setFloat(frame, moonBrightness[Math.floorMod(phase, moonBrightness.length)]);
            starBrightness.setFloat(frame, sky.starBrightness());
            double turns = sky.sunAngle() / (Math.PI * 2.0D);
            dayTime.setFloat(frame, (float) (turns - Math.floor(turns)));
            float[] color = (float[]) skyColor.get(frame);
            color[0] = sky.color().red();
            color[1] = sky.color().green();
            color[2] = sky.color().blue();
        } else {
            ((Vector3f) sunDir.get(frame)).set(0.0f, 1.0f, 0.0f);
            ((Vector3f) moonDir.get(frame)).set(0.0f, -1.0f, 0.0f);
            starBrightness.setFloat(frame, 0.0f);
        }
        rain.setFloat(frame, sky.rain());
        thunder.setFloat(frame, sky.thunder());
        cloudShade.setFloat(frame, 0.0f);
        fogType.setInt(frame, fogType(environment.world().eyeMedium()));
        underwater.setBoolean(frame, environment.world().eyeMedium() == EnvironmentState.EyeMedium.WATER);
        EnvironmentState.Fog fog = environment.fog();
        float[] fogRgba = (float[]) fogColor.get(frame);
        fogRgba[0] = fog.color().red();
        fogRgba[1] = fog.color().green();
        fogRgba[2] = fog.color().blue();
        fogRgba[3] = destination == 0 ? Math.min(Math.max((64.0f - fog.end()) / 32.0f, 0.0f), 1.0f) : 1.0f;
        Minecraft minecraft = Minecraft.getInstance();
        fogEnvStart.setFloat(frame, fog.start());
        fogEnvEnd.setFloat(frame, fog.end());
        fogSkyEnd.setFloat(frame, Math.min(minecraft.options.getEffectiveRenderDistance() * 16.0f, fog.skyEnd()));
        fogCloudEnd.setFloat(frame, Math.min(minecraft.options.cloudRange().get() * 16.0f, fog.cloudEnd()));
        eyeSkyLight.setInt(frame, environment.dimension().hasSkyLight() ? environment.world().skyLight() : 0);
        // The main shadow map covers another dimension. Use Metal's skylight falloff for unshadowed terrain.
        shadowsEnabled.setBoolean(frame, false);
        biomeDry.setFloat(frame, 0.0f);
        return phase;
    }

    /**
     * The game's fog in the Nether and the End as Metal Shaders' dims module takes it over in its own fog hook: the vanilla
     * fog it was, capped by the client's render distance, goes to the dims module (its fog density follows that end), and the
     * frame's environmental fog moves out of reach or to the Nether's view cull. Must run with the destination's dims state.
     */
    private void ownFog(int destination, EnvironmentState environment, Object frame) throws ReflectiveOperationException {
        EnvironmentState.Fog fog = environment.fog();
        if (destination == 0 || !(boolean) dimsOn.invoke(null) || fog.end() < 24.0f) {
            return;
        }
        float reach = Minecraft.getInstance().options.getEffectiveRenderDistance() * 16.0f;
        float end = Math.min(fog.end(), destination == 1 ? Math.min(reach, 192.0f) * 0.5f : reach);
        dimsVanillaFog.invoke(null, Math.min(fog.start(), end * 0.5f), end);
        float cull = destination == 1 ? (float) dimsNetherCull.invoke(null, end) : 0.0f;
        fogEnvStart.setFloat(frame, cull > 0.0f ? cull * 0.96f : 1_000_000.0f);
        fogEnvEnd.setFloat(frame, cull > 0.0f ? cull : 1_000_001.0f);
    }

    static int fogType(EnvironmentState.EyeMedium medium) {
        return switch (medium) {
            case NONE -> 0;
            case WATER -> 1;
            case LAVA -> 2;
            case POWDER_SNOW -> 3;
        };
    }

    private static Holder<Biome> biome(ClientLevel level, EnvironmentState environment) {
        if (level == null) {
            return null;
        }
        ResourceKey<Biome> key = ResourceKey.create(Registries.BIOME, Identifier.parse(environment.world().biomeKey()));
        return level.registryAccess().lookupOrThrow(Registries.BIOME).get(key).map(reference -> (Holder<Biome>) reference).orElse(null);
    }

    private static void copy(Field field, Object from, Object to) throws IllegalAccessException {
        Class<?> type = field.getType();
        Object value = field.get(from);
        if (Modifier.isFinal(field.getModifiers())) {
            if (value instanceof float[] source) {
                System.arraycopy(source, 0, (float[]) field.get(to), 0, source.length);
            } else if (value instanceof Matrix4f source) {
                ((Matrix4f) field.get(to)).set(source);
            } else if (value instanceof Matrix4f[] source) {
                Matrix4f[] target = (Matrix4f[]) field.get(to);
                for (int index = 0; index < source.length; index++) {
                    target[index].set(source[index]);
                }
            } else if (value instanceof Vector3f source) {
                ((Vector3f) field.get(to)).set(source);
            }
        } else if (type.isPrimitive() || value == null || type == String.class) {
            field.set(to, value);
        }
    }

    /** The static fields of a class that hold state between frames: every non-final one and the contents of its final float arrays and vectors. */
    private static List<Field> staticState(Class<?> type) {
        List<Field> state = new ArrayList<>();
        for (Field field : type.getDeclaredFields()) {
            int modifiers = field.getModifiers();
            Class<?> fieldType = field.getType();
            boolean mutable = !Modifier.isFinal(modifiers) && (fieldType.isPrimitive() || fieldType == String.class);
            boolean contents = Modifier.isFinal(modifiers) && (fieldType == float[].class || fieldType == Vector3f.class);
            if (Modifier.isStatic(modifiers) && (mutable || contents)) {
                field.setAccessible(true);
                state.add(field);
            }
        }
        return state;
    }

    private static Object[] save(List<Field> fields) throws IllegalAccessException {
        Object[] saved = new Object[fields.size()];
        for (int index = 0; index < saved.length; index++) {
            Object value = fields.get(index).get(null);
            saved[index] = value instanceof float[] array ? array.clone() : value instanceof Vector3f vector ? new Vector3f(vector) : value;
        }
        return saved;
    }

    private static void restore(List<Field> fields, Object[] saved) {
        try {
            for (int index = 0; index < saved.length; index++) {
                Field field = fields.get(index);
                Object value = saved[index];
                if (value instanceof float[] array) {
                    System.arraycopy(array, 0, (float[]) field.get(null), 0, array.length);
                } else if (value instanceof Vector3f vector) {
                    ((Vector3f) field.get(null)).set(vector);
                } else {
                    field.set(null, value);
                }
            }
        } catch (IllegalAccessException failure) {
            throw new IllegalStateException("Metal Shaders' shading state could not be restored", failure);
        }
    }
}
