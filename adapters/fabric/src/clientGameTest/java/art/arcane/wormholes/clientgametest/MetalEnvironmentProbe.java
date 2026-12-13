package art.arcane.wormholes.clientgametest;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Locale;

/** Logs Metal Shaders' live frame and look next to the frame the last streamed view was given, term by term. */
final class MetalEnvironmentProbe {
    static final String LINE = "WORMHOLES_ENV";
    private static final Logger LOGGER = LoggerFactory.getLogger("WormholesClientGameTest");

    private MetalEnvironmentProbe() {
    }

    static void log(String name) {
        try {
            ClassLoader loader = MetalEnvironmentProbe.class.getClassLoader();
            Class<?> shade = Class.forName("mcopt.metal.shade.Shade", true, loader);
            Object frame = shade.getMethod("frame").invoke(null);
            ByteBuffer home = ByteBuffer.allocateDirect(1024).order(ByteOrder.LITTLE_ENDIAN);
            frame.getClass().getMethod("pack", ByteBuffer.class).invoke(frame, home);
            Class<?> bindings = Class.forName("mcopt.metal.shade.ShadeBindings", true, loader);
            Method currentLook = bindings.getDeclaredMethod("currentLook");
            currentLook.setAccessible(true);
            ByteBuffer look = ((ByteBuffer) currentLook.invoke(null)).duplicate().order(ByteOrder.LITTLE_ENDIAN);
            float gpu = (float) bindings.getMethod("gpuExposure").invoke(null);
            float metered = (float) bindings.getMethod("gpuMeteredLog2").invoke(null);
            Class<?> streamed = Class.forName("art.arcane.wormholes.modded.client.render.metal.MetalStreamedShading", true, loader);
            Field viewField = streamed.getDeclaredField("frame");
            viewField.setAccessible(true);
            ByteBuffer view = ((ByteBuffer) viewField.get(streamed.getField("INSTANCE").get(null))).duplicate().order(ByteOrder.LITTLE_ENDIAN);
            LOGGER.info("{} name={} side=home gpuExposure={} meteredLog2={} {}", LINE, name, f(gpu), f(metered), frame(home));
            LOGGER.info("{} name={} side=view {}", LINE, name, frame(view));
            LOGGER.info("{} name={} side=look {}", LINE, name, look(look));
            Object instance = streamed.getField("INSTANCE").get(null);
            Field foreignField = streamed.getDeclaredField("foreign");
            foreignField.setAccessible(true);
            int foreign = foreignField.getInt(instance);
            if (foreign >= 0) {
                Field dimensionsField = streamed.getDeclaredField("dimensions");
                dimensionsField.setAccessible(true);
                Object dimensions = dimensionsField.get(instance);
                Method viewLook = dimensions.getClass().getDeclaredMethod("look", int.class);
                viewLook.setAccessible(true);
                ByteBuffer destination = ((ByteBuffer) viewLook.invoke(dimensions, foreign)).duplicate().order(ByteOrder.LITTLE_ENDIAN);
                LOGGER.info("{} name={} side=viewLook {}", LINE, name, look(destination));
            }
        } catch (ReflectiveOperationException | RuntimeException failure) {
            LOGGER.info("{} name={} unavailable: {}", LINE, name, failure.toString());
        }
    }

    private static String frame(ByteBuffer b) {
        return String.format(Locale.ROOT, "dim=%d fogType=%d shadows=%d dimsLit=%d sunDir=%s lightDir=%s sun=%s ambSky=%s ambGround=%s toward=%s away=%s block=%s fog=%s fogRange=%s fogSky=%s time=%s atmo=%s eyeSky=%d horizon0=%s horizon1=%s horizon2=%s weather=%s",
            b.getInt(960), b.getInt(964), b.getInt(968), ((int) b.getFloat(1000) & 8388608) != 0 ? 1 : 0, v(b, 480), v(b, 528), v(b, 544), v(b, 560), v(b, 576),
            v(b, 928), v(b, 944), v(b, 592), v(b, 608), v(b, 624), v(b, 640), v(b, 864), v(b, 912), b.getInt(988), v(b, 688), v(b, 704), v(b, 720), v(b, 880));
    }

    private static String look(ByteBuffer look) {
        return String.format(Locale.ROOT, "exposureRef=%s ambientArt=%s grade0=%s wb=%s tone=%s output=%s bloom=%s dims=%s grade2=%s grade3=%s gradeIn0=%s gradeOut0=%s",
            v(look, 1008), v(look, 288), v(look, 320), v(look, 336), v(look, 384), v(look, 400), v(look, 416), v(look, 752), v(look, 352), v(look, 368),
            v(look, 816), v(look, 864));
    }

    private static String v(ByteBuffer b, int at) {
        return "(" + f(b.getFloat(at)) + "," + f(b.getFloat(at + 4)) + "," + f(b.getFloat(at + 8)) + "," + f(b.getFloat(at + 12)) + ")";
    }

    private static String f(float value) {
        return String.format(Locale.ROOT, "%.4g", value);
    }
}
