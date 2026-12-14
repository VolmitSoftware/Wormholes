package art.arcane.wormholes.modded.client.render.metal;

import art.arcane.wormholes.test.PortalShaderSources;
import com.mojang.renderpearl.api.pipeline.SpvModule;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import mcopt.metal.shade.ShadeMsl;
import mcopt.metal.shade.water.ShadeWater;
import mcopt.metal.shade.weather.ShadeWeather;

/** Compile the live portal shaders through the installed Metal backend without initializing a game client. */
public final class PortalMetalSources {
    // The mod normally receives remapped bindings from RenderPearl. Use Shaderc's automatic slots
    // here and bind those same slots in Raster.swift. Only the translator runs, without a device.
    private static String translate(String shader, boolean vertex, String defines) throws Exception {
        String src = PortalShaderSources.load(PortalMetalSources.class.getClassLoader(), "assets/wormholes/shaders/core/" + shader + "." + (vertex ? "vsh" : "fsh"));
        src = src.replace("#version 330", "#version 330\n#define RENDERPEARL_DEPTH_IS_ZERO_TO_ONE\n#define PORTAL_SHADOW\n" + defines);
        return PortalShaderSources.compile(shader, vertex, src, module -> {
            var translator = Class.forName("mcopt.metal.MetalPipeline").getDeclaredMethod("translateNow", SpvModule.class, int.class, boolean.class);
            translator.setAccessible(true);
            Object translated = translator.invoke(null, module, 8, false);
            var method = translated.getClass().getDeclaredMethod("msl");
            method.setAccessible(true);
            return (String)method.invoke(translated);
        });
    }

    public static void main(String[] args) throws Exception {
        Path dir = Files.createDirectories(Path.of(args[0]));
        for (String mode : List.of("direct", "motion", "composite", "depth")) {
            String defines = switch (mode) {
                case "direct" -> "#define PORTAL_DIRECT";
                case "motion" -> "#define PORTAL_MOTION";
                case "depth" -> "#define DIRECT_DEPTH";
                default -> "";
            };
            Files.writeString(dir.resolve(mode + ".vs.metal"), translate("portal_composite", true, defines));
            Files.writeString(dir.resolve(mode + ".fs.metal"), translate(mode.equals("depth") ? "portal_view_depth" : "portal_composite", false, defines));
        }
        for (boolean vertex : List.of(false, true)) {
            Files.writeString(dir.resolve(vertex ? "history.vs.metal" : "history.fs.metal"),
                translate("portal_stencil_aperture", vertex, "#define PORTAL_HISTORY"));
        }
        Files.write(dir.resolve("weather.cpu"), MetalCloudTextures.bakeWeather()[0]);
        Files.write(dir.resolve("noise.cpu"), MetalCloudTextures.bakeNoise()[0]);
        String clouds = ShadeMsl.resource("clouds.metal");
        var msl = new MetalPortalMsl(ShadeMsl.prelude(), ShadeWeather.prelude(true) + "\n" + ShadeWater.prelude(), clouds, ShadeMsl.resource("sky_lut.metal"));
        String mismatch = MetalPortalMsl.cloudSkyMismatch(clouds);
        if (!msl.foreignSky() || !msl.shadesWater() || mismatch != null) {
            throw new AssertionError("sky=" + msl.foreignSky() + ", water=" + msl.shadesWater() + ", clouds=" + mismatch);
        }
        Files.writeString(dir.resolve("sky.vs.metal"), msl.skyVertex());
        Files.writeString(dir.resolve("sky.fs.metal"), msl.skyFragment());
        Files.writeString(dir.resolve("terrain.vs.metal"), msl.blockVertex(translate("portal_block", true, "")));
        for (boolean rgss : List.of(false, true)) {
            String base = rgss ? "#define USE_RGSS\n" : "";
            for (String layer : List.of("solid", "cutout", "translucent")) {
                String source = translate("portal_block", false, base + (layer.equals("cutout") ? "#define ALPHA_CUTOUT 0.1\n" : ""));
                String patched = layer.equals("translucent") ? msl.translucentFragment(source) : msl.blockFragment(source);
                Files.writeString(dir.resolve(layer + (rgss ? "_rgss" : "") + ".fs.metal"), patched);
            }
        }
    }
}
