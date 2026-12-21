package art.arcane.automator;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.ExecutionException;

final class PlaytestOps {
    private static final ThreadMXBean THREADS = ManagementFactory.getThreadMXBean();

    private static BufferedWriter trace;
    private static long renderStartCpu;
    private static long previousEndCpu;
    private static String burstName;
    private static int burstIndex;
    private static int burstCount;
    private static final List<Method> WATCHES = new ArrayList<>();

    private PlaytestOps() {
    }

    static void beginFrame() {
        if (trace != null) {
            renderStartCpu = THREADS.getCurrentThreadCpuTime();
        }
    }

    static void endFrame(Minecraft client, Path output, long frame) {
        if (trace != null) {
            long now = System.nanoTime();
            long cpu = THREADS.getCurrentThreadCpuTime();
            write("F " + frame + " " + now + " " + (cpu - renderStartCpu) + " " + (previousEndCpu == 0L ? 0L : cpu - previousEndCpu));
            previousEndCpu = cpu;
            for (Method watched : WATCHES) {
                write("P " + frame + " " + watched.getDeclaringClass().getSimpleName() + "#" + watched.getName() + " " + read(watched).replace('\n', ' '));
            }
        }
        if (burstName != null) {
            String name = burstName + "-" + String.format("%02d", burstIndex) + ".png";
            Screenshot.grab(output.toFile(), name, ClientGui.mainTarget(client), 1, message -> { });
            write("B " + frame + " " + name);
            burstIndex++;
            if (burstIndex >= burstCount) {
                burstName = null;
            }
        }
    }

    static void createWorld(Minecraft client, JsonObject input) {
        if (client.level != null || client.getConnection() != null) {
            throw new IllegalStateException("Disconnect before creating a world");
        }
        String name = input.get("name").getAsString();
        if (!name.matches("[A-Za-z0-9_-]{1,40}")) {
            throw new IllegalArgumentException("World name must contain 1-40 letters, digits, dashes or underscores");
        }
        long seed = input.get("seed").getAsLong();
        LevelSettings settings = new LevelSettings(name, GameType.CREATIVE,
                new LevelSettings.DifficultySettings(Difficulty.NORMAL, false, false), true, WorldDataConfiguration.DEFAULT);
        WorldOptions options = new WorldOptions(seed, true, false);
        client.createWorldOpenFlows().createFreshLevel(name, settings, options, WorldPresets::createNormalWorldDimensions, new TitleScreen());
    }

    static void trace(Path output, JsonObject input, long frame) {
        String action = input.get("action").getAsString();
        try {
            if (action.equals("start")) {
                if (trace != null) {
                    throw new IllegalStateException("A trace is already running");
                }
                Path path = output.resolve(input.get("name").getAsString() + ".trace");
                trace = Files.newBufferedWriter(path, StandardCharsets.UTF_8);
                previousEndCpu = 0L;
                trace.write("# F frame nanoTime renderFrameCpuNanos loopCpuNanos | M frame nanoTime label | B frame burstFile | P frame probeValue\n");
            } else if (action.equals("stop")) {
                if (trace != null) {
                    trace.close();
                    trace = null;
                }
            } else {
                throw new IllegalArgumentException("trace action must be start or stop");
            }
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    static void mark(String label, long frame) {
        write("M " + frame + " " + System.nanoTime() + " " + label.replace('\n', ' '));
    }

    static void burst(JsonObject input) {
        String name = input.get("name").getAsString();
        if (!name.matches("[A-Za-z0-9_-]{1,80}")) {
            throw new IllegalArgumentException("Burst name must contain 1-80 letters, digits, dashes or underscores");
        }
        int count = input.get("count").getAsInt();
        if (count < 1 || count > 64) {
            throw new IllegalArgumentException("Burst count must be between 1 and 64");
        }
        burstName = name;
        burstIndex = 0;
        burstCount = count;
    }

    static boolean bursting() {
        return burstName != null;
    }

    static void option(Minecraft client, JsonObject input) {
        if (input.has("renderDistance")) {
            client.options.renderDistance().set(input.get("renderDistance").getAsInt());
        }
        if (input.has("camera")) {
            client.options.setCameraType(CameraType.valueOf(input.get("camera").getAsString()));
        }
        client.options.save();
    }

    static void reload(Minecraft client) {
        client.reloadResourcePacks();
    }

    /** Calls the 26.4.1 renderer's pack-view setter when present; reports the dimension pipeline counters either way. */
    static String packViews(JsonObject input) {
        ClassLoader loader = PlaytestOps.class.getClassLoader();
        try {
            if (input.has("on")) {
                Class<?> renderer = Class.forName("art.arcane.wormholes.modded.client.render.ClientPortalRenderer", false, loader);
                renderer.getMethod("packViews", boolean.class).invoke(null, input.get("on").getAsBoolean());
            }
            Class<?> pipelines = Class.forName("art.arcane.wormholes.modded.client.render.iris.IrisDimensionPipelines", false, loader);
            Object diagnostics = pipelines.getMethod("diagnostics").invoke(null);
            Class<?> type = diagnostics.getClass();
            long creationNanos = (long) type.getMethod("creationNanos").invoke(diagnostics);
            return "pipelines=" + type.getMethod("pipelines").invoke(diagnostics) + " creations="
                + type.getMethod("creations").invoke(diagnostics) + " creationMs=" + creationNanos / 1_000_000L
                + " destructions=" + type.getMethod("destructions").invoke(diagnostics);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("pack-view toggle unavailable in this Wormholes jar", failure);
        }
    }

    /** Reads a no-argument Wormholes method once ("call") or adds it to the methods traced every frame ("watch"); "unwatch" clears them. */
    static String probe(JsonObject input) {
        String action = input.get("action").getAsString();
        if (action.equals("unwatch")) {
            WATCHES.clear();
            return "unwatched";
        }
        Method method = method(input.get("class").getAsString(), input.get("method").getAsString());
        if (action.equals("watch")) {
            WATCHES.add(method);
            return "watching " + method;
        }
        if (action.equals("call")) {
            return read(method);
        }
        throw new IllegalArgumentException("probe action must be call, watch or unwatch");
    }

    private static Method method(String className, String methodName) {
        if (!className.startsWith("art.arcane.wormholes.")) {
            throw new IllegalArgumentException("probe reads Wormholes classes only");
        }
        try {
            Method method = Class.forName(className, false, PlaytestOps.class.getClassLoader()).getDeclaredMethod(methodName);
            if (method.getParameterCount() != 0) {
                throw new IllegalArgumentException("probe methods take no arguments");
            }
            method.setAccessible(true);
            return method;
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("probe target unavailable: " + className + "." + methodName, failure);
        }
    }

    private static String read(Method method) {
        try {
            Object owner = null;
            if (!Modifier.isStatic(method.getModifiers())) {
                Method instance = method.getDeclaringClass().getDeclaredMethod("instance");
                instance.setAccessible(true);
                owner = instance.invoke(null);
            }
            return String.valueOf(method.invoke(owner));
        } catch (ReflectiveOperationException failure) {
            return "error " + failure;
        }
    }

    /** The integrated server's portal registry: world key and aperture cells of every portal, read on the server thread. */
    static JsonArray serverPortals(Minecraft client) {
        MinecraftServer server = client.getSingleplayerServer();
        if (server == null) {
            throw new IllegalStateException("No integrated server");
        }
        try {
            return server.submit(() -> readServerPortals(server)).get();
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(failure);
        } catch (ExecutionException failure) {
            throw new IllegalStateException("server portals unreadable", failure.getCause());
        }
    }

    private static JsonArray readServerPortals(MinecraftServer server) {
        JsonArray result = new JsonArray();
        try {
            Class<?> runtimeType = Class.forName("art.arcane.wormholes.modded.WormholesModRuntime", false, PlaytestOps.class.getClassLoader());
            Object runtime = runtimeType.getMethod("forServer", MinecraftServer.class).invoke(null, server);
            Object registry = runtimeType.getMethod("portals").invoke(runtime);
            List<?> portals = (List<?>) registry.getClass().getMethod("snapshot").invoke(registry);
            for (Object portal : portals) {
                JsonObject entry = new JsonObject();
                entry.addProperty("world", String.valueOf(call(portal, "getWorldKey")));
                entry.addProperty("id", String.valueOf(call(portal, "getId")));
                JsonArray cells = new JsonArray();
                for (Object cell : (Collection<?>) call(call(portal, "getGeometry"), "getBlockPositions")) {
                    JsonArray position = new JsonArray();
                    position.add((int) Math.floor(((Number) call(cell, "x")).doubleValue()));
                    position.add((int) Math.floor(((Number) call(cell, "y")).doubleValue()));
                    position.add((int) Math.floor(((Number) call(cell, "z")).doubleValue()));
                    cells.add(position);
                }
                entry.add("cells", cells);
                result.add(entry);
            }
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("server portal registry unavailable", failure);
        }
        return result;
    }

    private static Object call(Object owner, String name) throws ReflectiveOperationException {
        Method method = owner.getClass().getMethod(name);
        method.setAccessible(true);
        return method.invoke(owner);
    }

    private static void write(String line) {
        if (trace == null) {
            return;
        }
        try {
            trace.write(line);
            trace.write('\n');
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}
