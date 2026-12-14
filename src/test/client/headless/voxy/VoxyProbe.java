import art.arcane.wormholes.modded.client.render.WormholesRenderers;
import art.arcane.wormholes.modded.client.render.sodium.SodiumCheck;
import art.arcane.wormholes.modded.client.render.stencil.PortalStencilRenderer;
import art.arcane.wormholes.modded.client.render.stencil.StencilLayers;
import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import com.llamalad7.mixinextras.MixinExtrasBootstrap;
import net.fabricmc.api.EnvType;
import net.fabricmc.loader.impl.launch.FabricLauncher;
import net.fabricmc.loader.impl.launch.FabricLauncherBase;
import org.spongepowered.asm.launch.MixinBootstrap;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.Mixins;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;

/** Apply one optional mixin using Fabric's real Mixin service without starting Minecraft. */
public abstract class VoxyProbe extends FabricLauncherBase {
    private static final String TARGET = "me.cortex.voxy.client.core.IVoxyRenderSystemHolder";
    private static final String CONFIG = "voxy-test.mixins.json";

    private static byte[] bytes(String name) throws Exception {
        try (var in = VoxyProbe.class.getClassLoader().getResourceAsStream(name.replace('.', '/') + ".class")) {
            return in == null ? null : in.readAllBytes();
        }
    }

    private static InputStream resource(String name) throws Exception {
        ClassLoader loader = VoxyProbe.class.getClassLoader();
        if (!CONFIG.equals(name)) {
            return loader.getResourceAsStream(name);
        }
        try (var in = loader.getResourceAsStream("wormholes.mixins.json")) {
            var config = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            config.remove("mixins");
            JsonArray client = config.getAsJsonArray("client");
            client.asList().removeIf(entry -> !entry.getAsString().startsWith("client.VoxyPortal"));
            if (client.isEmpty()) throw new AssertionError("No Voxy hooks in the packaged mixin configuration");
            return new ByteArrayInputStream(config.toString().getBytes(StandardCharsets.UTF_8));
        }
    }

    public static void main(String[] args) throws Exception {
        SodiumCheck.run();
        ClassLoader loader = VoxyProbe.class.getClassLoader();
        setProperties(new HashMap<>());
        setLauncher((FabricLauncher) Proxy.newProxyInstance(loader, new Class<?>[]{FabricLauncher.class},
            (proxy, method, params) -> switch (method.getName()) {
                case "getClassByteArray" -> bytes((String) params[0]);
                case "getResourceAsStream" -> resource((String) params[0]);
                case "getTargetClassLoader" -> loader;
                case "getEnvironmentType" -> EnvType.CLIENT;
                case "isDevelopment", "isClassLoaded" -> false;
                case "getClassPath" -> List.of();
                default -> throw new IllegalArgumentException(method.toString());
            }));
        MixinBootstrap.init();
        MixinExtrasBootstrap.init();
        Mixins.addConfiguration(CONFIG);
        finishMixinBootstrapping();
        var transformer = (IMixinTransformer) MixinEnvironment.getCurrentEnvironment().getActiveTransformer();
        byte[] result = transformer.transformClassBytes(TARGET, TARGET, bytes(TARGET));
        Class<?> cls = new ClassLoader(loader) {
            Class<?> define() {
                return defineClass(TARGET, result, 0, result.length);
            }
        }.define();
        if (!WormholesRenderers.installed(WormholesRenderers.VOXY)) throw new AssertionError("Voxy missing");
        // Defining the transformed interface also checks the JVM return type after mixin remapping.
        var hook = Arrays.stream(cls.getDeclaredMethods())
            .filter(m -> m.getName().endsWith("wormholes$outerRenderer")).findFirst().orElseThrow();
        hook.setAccessible(true);
        Object holder = Proxy.newProxyInstance(cls.getClassLoader(), new Class<?>[]{cls}, (proxy, method, params) -> null);
        var renderer = PortalStencilRenderer.instance();
        var field = renderer.getClass().getDeclaredField("layers");
        field.setAccessible(true);
        var layers = (StencilLayers) field.get(renderer);
        for (int mask = 0; mask < 256; mask++) {
            layers.beginFrame(8);
            for (int i = 0; i < 8; i++) {
                if (hook.invoke(null, holder) != (i == 0 ? holder : null)) throw new AssertionError(i);
                if (hook.invoke(null, (Object) null) != null) throw new AssertionError();
                layers.enter((mask & (1 << i)) != 0);
            }
            for (int i = 8; i > 0; i--) {
                if (hook.invoke(null, holder) != null) throw new AssertionError(i);
                layers.exit();
            }
            if (hook.invoke(null, holder) != holder) throw new AssertionError(mask);
        }
        System.out.println("PASS Voxy holder isolation and restoration at depths 0..8, 256 mirror paths");
    }
}
