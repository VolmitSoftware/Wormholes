package art.arcane.wormholes.modded.client.render.metal;

import art.arcane.optics.stream.EnvironmentState;
import art.arcane.wormholes.modded.client.render.StreamedShading;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Metal stops updating its cloud uniforms outside the Overworld. Pack the same module's weather
 * and lighting for the remote sky without touching the engine's temporal or GPU resources. */
final class MetalDestinationClouds {
    private static final Logger LOGGER = LoggerFactory.getLogger(MetalDestinationClouds.class);
    private static final String PACKAGE = "mcopt.metal.shade.";
    private static final int LAYER_CAMERA_Y = 168;
    private static final int ORIGIN = 192;
    private static final int CELL_SCALE = 448;
    private static final int BILLOW_SCALE = 452;
    private static final int CIRRUS_CAMERA = 312;
    private static final double WEATHER_PERIOD = 16384.0D;
    private static final double NOISE_PERIOD = 7680.0D;
    private static final double CIRRUS_COS = Math.cos(0.52f);
    private static final double CIRRUS_SIN = Math.sin(0.52f);

    private final ByteBuffer packed = ByteBuffer.allocateDirect(StreamedShading.CLOUD_BYTES).order(ByteOrder.LITTLE_ENDIAN);
    private final Object params;
    private final Object weather;
    private final long seed;
    private final Method update;
    private final Method pack;
    private final Method scale;
    private final Method checker;
    private final Field frameHeight;
    private final Field partialTick;
    private final Field historyHeight;
    private final Field checkerSize;
    private final Method setting;
    private final Method base;
    private final Method thickness;
    private final Method opacity;
    private final Method mode;
    private final Field bottom;
    private final Field top;
    private final Field density;
    private final Field flags;
    private final Field coverage;
    private final Field shadowStrength;
    private final boolean enabled;
    private boolean failed;
    private boolean visible;

    private MetalDestinationClouds(ClassLoader loader, Class<?> frame) throws ReflectiveOperationException {
        Class<?> config = Class.forName(PACKAGE + "clouds.CloudConfig", true, loader);
        Class<?> data = Class.forName(PACKAGE + "clouds.CloudParams", true, loader);
        Class<?> climate = Class.forName(PACKAGE + "clouds.CloudWeather", true, loader);
        params = data.getConstructor().newInstance();
        weather = climate.getConstructor().newInstance();
        enabled = Class.forName(PACKAGE + "clouds.ShadeClouds", true, loader).getField("ON").getBoolean(null);
        setting = Class.forName(PACKAGE + "ShadeSettings", true, loader).getMethod("clouds");
        seed = config.getField("SEED").getLong(null);
        update = climate.getMethod("update", double.class, float.class, float.class, float.class, boolean.class, long.class);
        pack = data.getMethod("pack", ByteBuffer.class, frame, climate);
        scale = config.getMethod("scale");
        checker = config.getMethod("checker");
        frameHeight = frame.getField("height");
        partialTick = frame.getField("partialTick");
        historyHeight = data.getField("histH");
        checkerSize = data.getField("checker");
        base = config.getMethod("base");
        thickness = config.getMethod("thickness");
        opacity = config.getMethod("userOpacity");
        mode = config.getMethod("modeBits");
        bottom = data.getField("base");
        top = data.getField("top");
        density = data.getField("opacity");
        flags = data.getField("mode");
        coverage = climate.getField("coverage");
        shadowStrength = data.getField("shadowStrength");
    }

    static MetalDestinationClouds bind(ClassLoader loader, Class<?> frame) {
        try {
            return new MetalDestinationClouds(loader, frame);
        } catch (ReflectiveOperationException failure) {
            LOGGER.warn("Metal cloud module unavailable for remote Overworld skies", failure);
            return null;
        }
    }

    /** Average direct light loss below the cloud layer. The GPU shadow texture belongs to the home world. */
    float prepare(Object frame, EnvironmentState environment, float step, boolean snap) {
        if (failed) {
            return 0.0f;
        }
        try {
            packWeather(frame, environment, step, snap);
            return visible ? shadowStrength.getFloat(params) * Math.clamp(coverage.getFloat(weather), 0.0f, 1.0f) : 0.0f;
        } catch (ReflectiveOperationException | RuntimeException failure) {
            visible = false;
            failed = true;
            LOGGER.warn("Metal cloud module disabled for remote Overworld skies", failure);
            return 0.0f;
        }
    }

    private void packWeather(Object frame, EnvironmentState environment, float step, boolean snap) throws ReflectiveOperationException {
        visible = enabled && environment.clouds().color().alpha() > 0 && (int) setting.invoke(null) <= 1
            && Minecraft.getInstance().gameRenderer.gameRenderState().optionsRenderState.cloudStatus != CloudStatus.OFF
            && !Boolean.getBoolean("mcopt.shade.clouds.pause");
        if (!visible) {
            return;
        }
        double day = (environment.world().clockTime() + partialTick.getFloat(frame)) / 24000.0;
        update.invoke(weather, day, environment.sky().rain(), environment.sky().thunder(), step, snap, seed);
        // CloudParams derives the ray footprint from the checkerboard history, even for a full-resolution march.
        int stride = Math.max(1, (int) checker.invoke(null));
        int pixels = Math.max(16, Math.round(frameHeight.getInt(frame) * (float) scale.invoke(null)));
        checkerSize.setInt(params, stride);
        historyHeight.setInt(params, Math.ceilDiv(pixels, stride) * stride);
        float height = (float) base.invoke(null);
        if (!Float.isFinite(height)) {
            height = environment.clouds().height() + 8.0F;
        }
        bottom.setFloat(params, height);
        top.setFloat(params, height + (float) thickness.invoke(null));
        density.setFloat(params, (float) opacity.invoke(null));
        flags.setInt(params, (int) mode.invoke(null));
        pack.invoke(params, packed.clear(), frame, weather);
    }

    /** Metal wraps each noise field at its own spatial period. Cirrus has an independent, fixed rotation. */
    static void writeCamera(ByteBuffer out, int start, double cameraX, double cameraY, double cameraZ, double[] wind) {
        double cells = period(WEATHER_PERIOD, out.getFloat(start + CELL_SCALE));
        double billows = period(NOISE_PERIOD, out.getFloat(start + BILLOW_SCALE));
        out.putFloat(start + LAYER_CAMERA_Y, (float) cameraY);
        out.putFloat(start + ORIGIN, (float) wrap(cameraX + wind[0], cells));
        out.putFloat(start + ORIGIN + 4, (float) wrap(cameraZ + wind[1], cells));
        out.putFloat(start + ORIGIN + 8, (float) wrap(cameraX + wind[2], billows));
        out.putFloat(start + ORIGIN + 12, (float) wrap(cameraZ + wind[3], billows));
        double cirrusX = cameraX + wind[4];
        double cirrusZ = cameraZ + wind[5];
        out.putFloat(start + CIRRUS_CAMERA, (float) wrap(cirrusX * CIRRUS_COS + cirrusZ * CIRRUS_SIN, WEATHER_PERIOD));
        out.putFloat(start + CIRRUS_CAMERA + 4, (float) wrap(-cirrusX * CIRRUS_SIN + cirrusZ * CIRRUS_COS, WEATHER_PERIOD));
    }

    private static double period(double tile, float scale) {
        return scale > 0.0f && Float.isFinite(scale) ? tile / scale : tile;
    }

    private static double wrap(double value, double period) {
        double remainder = value % period;
        return remainder < 0.0D ? remainder + period : remainder;
    }

    ByteBuffer parameters() {
        return visible ? packed : null;
    }
}
