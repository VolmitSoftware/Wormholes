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
import java.util.HashMap;
import java.util.List;

/** Apply a subset of the packaged hooks using Fabric's Mixin service without starting Minecraft. */
abstract class RendererMixinProbe extends FabricLauncherBase {
    private static final String CONFIG = "renderer-test.mixins.json";

    static byte[] bytes(String name) throws Exception {
        try (var in = RendererMixinProbe.class.getClassLoader().getResourceAsStream(name.replace('.', '/') + ".class")) {
            return in == null ? null : in.readAllBytes();
        }
    }

    private static InputStream resource(String name, String packagedConfig, List<String> prefixes) throws Exception {
        ClassLoader loader = RendererMixinProbe.class.getClassLoader();
        if (!CONFIG.equals(name)) {
            return loader.getResourceAsStream(name);
        }
        try (var in = loader.getResourceAsStream(packagedConfig)) {
            if (in == null) throw new AssertionError("Missing mixin configuration " + packagedConfig);
            var config = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            config.remove("mixins");
            JsonArray client = config.getAsJsonArray("client");
            client.asList().removeIf(entry -> prefixes.stream().noneMatch(entry.getAsString()::startsWith));
            if (client.isEmpty()) throw new AssertionError("Missing packaged hooks " + prefixes);
            return new ByteArrayInputStream(config.toString().getBytes(StandardCharsets.UTF_8));
        }
    }

    /** Keep nested classes and package-private collaborators in the same loader as the patched class. */
    static ClassLoader transformFamily(String target, String prefix, String family, String... related) throws Exception {
        IMixinTransformer transformer = boot(prefix);
        var transformed = new HashMap<String, byte[]>();
        transformed.put(target, transform(target, transformer));
        for (String name : related) {
            transformed.put(name, transform(name, transformer));
        }
        return new ClassLoader(RendererMixinProbe.class.getClassLoader()) {
            @Override
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (!name.startsWith(family)) return super.loadClass(name, resolve);
                synchronized (getClassLoadingLock(name)) {
                    Class<?> cls = findLoadedClass(name);
                    if (cls == null) {
                        try {
                            byte[] bytes = transformed.get(name);
                            if (bytes == null) bytes = RendererMixinProbe.bytes(name);
                            if (bytes == null) throw new ClassNotFoundException(name);
                            cls = defineClass(name, bytes, 0, bytes.length);
                        } catch (Exception failure) {
                            throw new ClassNotFoundException(name, failure);
                        }
                    }
                    if (resolve) resolveClass(cls);
                    return cls;
                }
            }
        };
    }

    static byte[] transform(String target, String prefix) throws Exception {
        return transform(target, boot(prefix));
    }

    private static IMixinTransformer boot(String prefix) {
        return boot("wormholes.mixins.json", List.of(prefix));
    }

    static IMixinTransformer boot(String packagedConfig, List<String> prefixes) {
        ClassLoader loader = RendererMixinProbe.class.getClassLoader();
        setProperties(new HashMap<>());
        setLauncher((FabricLauncher) Proxy.newProxyInstance(loader, new Class<?>[]{FabricLauncher.class},
            (proxy, method, params) -> switch (method.getName()) {
                case "getClassByteArray" -> bytes((String) params[0]);
                case "getResourceAsStream" -> resource((String) params[0], packagedConfig, prefixes);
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
        return (IMixinTransformer) MixinEnvironment.getCurrentEnvironment().getActiveTransformer();
    }

    static byte[] transform(String target, IMixinTransformer transformer) throws Exception {
        byte[] input = bytes(target);
        if (input == null) throw new AssertionError("Missing target " + target);
        byte[] output = transformer.transformClassBytes(target, target, input);
        if (java.util.Arrays.equals(input, output)) throw new AssertionError("No mixin applied to " + target);
        return output;
    }
}
