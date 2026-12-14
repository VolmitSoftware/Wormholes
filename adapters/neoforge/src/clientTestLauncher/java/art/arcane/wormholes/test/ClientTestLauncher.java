package art.arcane.wormholes.test;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModLoadingException;
import net.neoforged.fml.loading.FMLLoader;
import net.neoforged.fml.startup.StartupArgs;
import org.junit.platform.launcher.LauncherSession;
import org.junit.platform.launcher.LauncherSessionListener;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

public final class ClientTestLauncher implements LauncherSessionListener {
    private ClassLoader previousLoader;
    private FMLLoader loader;

    @Override
    public void launcherSessionOpened(LauncherSession session) {
        previousLoader = Thread.currentThread().getContextClassLoader();
        try {
            // FML rewrites config/fml.toml during startup. Concurrent forks must never parse
            // another worker's half-written configuration or touch a developer's config.
            Path root = Path.of(System.getProperty("wormholes.clientTestRoot", "build/client-junit"));
            Path game = Files.createDirectories(root.resolve("worker-" + System.getProperty("org.gradle.test.worker", "local")));
            loader = FMLLoader.create(new StartupArgs(game, true, Dist.CLIENT, false,
                new String[0], Set.of(), List.of(), previousLoader));
            if (loader.getLoadingModList().hasErrors()) {
                throw new ModLoadingException(loader.getLoadingModList().getModLoadingIssues());
            }
            loader.getCurrentClassLoader().loadClass("art.arcane.wormholes.modded.MinecraftTestBase")
                .getMethod("bootstrap").invoke(null);
        } catch (IOException | ReflectiveOperationException failure) {
            close();
            throw new IllegalStateException("Cannot bootstrap client test registries", failure);
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    @Override
    public void launcherSessionClosed(LauncherSession session) {
        close();
    }

    private void close() {
        try {
            if (loader != null) {
                loader.close();
                loader = null;
            }
        } finally {
            Thread.currentThread().setContextClassLoader(previousLoader);
        }
    }
}
