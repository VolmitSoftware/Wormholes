package art.arcane.wormholes.modded.client.world;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** Holds the scene of every client level and installs one in Minecraft while it is shown. */
final class SceneRegistry {
    private static final Logger LOGGER = LoggerFactory.getLogger("Wormholes");
    static final Map<ClientLevel, LevelScene> SCENES = new IdentityHashMap<>();
    static ClientLevel main;
    private static ClientLevel shown;

    private SceneRegistry() {
    }

    static void track() {
        if (main != null) {
            return;
        }
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) {
            return;
        }
        main = level;
        LevelScene scene = new LevelScene(level);
        scene.wrapInstalled();
        scene.atmosphere(LevelAtmosphere.installed(level));
        SCENES.put(level, scene);
    }

    /** The scene of {@code level}, which may have no engine yet. */
    static LevelScene known(ClientLevel level) {
        track();
        return SCENES.computeIfAbsent(level, LevelScene::new);
    }

    /** The scene of {@code level} with an engine. */
    static LevelScene built(ClientLevel level) {
        LevelScene scene = known(level);
        if (!scene.built()) {
            scene.build();
            try {
                show(scene, scene::enterLevel);
            } catch (RuntimeException failure) {
                release(level);
                throw failure;
            }
        }
        return scene;
    }

    static void show(ClientLevel level, Runnable action) {
        LevelScene scene = SCENES.get(level);
        if (scene == null || !scene.built() || level == main && shown == null) {
            action.run();
        } else {
            show(scene, action);
        }
    }

    static boolean showing(ClientLevel level) {
        return shown != null && shown == level;
    }

    static boolean showingOther() {
        return shown != null;
    }

    /** Rebuilds the terrain of every engine but the main one. */
    static void reloadOthers() {
        for (LevelScene scene : new ArrayList<>(SCENES.values())) {
            if (scene.level() != main && scene.built()) {
                show(scene, scene::reload);
            }
        }
    }

    static void endFrame() {
        for (LevelScene scene : SCENES.values()) {
            if (scene.finishFrame() && scene.level() != main) {
                scene.endFrame();
            }
        }
    }

    static void release(ClientLevel level) {
        if (level == main) {
            return;
        }
        LevelScene scene = SCENES.remove(level);
        if (scene != null) {
            dispose(scene);
        }
    }

    static void releaseAll() {
        ClientLevel previous = main;
        List<LevelScene> scenes = new ArrayList<>(SCENES.values());
        SCENES.clear();
        main = null;
        shown = null;
        SceneDiscovery.cancel();
        RuntimeException first = null;
        for (LevelScene scene : scenes) {
            try {
                if (scene.level() == previous) {
                    scene.closeAtmosphere();
                } else {
                    dispose(scene);
                }
            } catch (RuntimeException failure) {
                if (first == null) {
                    first = failure;
                } else {
                    first.addSuppressed(failure);
                }
            }
        }
        if (first != null) {
            LOGGER.error("Unable to release every client level", first);
        }
    }

    /** Makes {@code scene} the main and only one, and releases the others as far as they can be. */
    static void keepOnly(LevelScene scene) {
        List<LevelScene> others = new ArrayList<>(SCENES.values());
        others.remove(scene);
        SCENES.clear();
        SCENES.put(scene.level(), scene);
        main = scene.level();
        for (LevelScene other : others) {
            try {
                dispose(other);
            } catch (RuntimeException failure) {
                LOGGER.error("Unable to release a level after an arrival", failure);
            }
        }
    }

    private static void show(LevelScene scene, Runnable action) {
        ClientLevel outer = shown;
        Runnable installed = SceneEngine.installed();
        shown = scene.level();
        try {
            scene.install();
            action.run();
        } finally {
            installed.run();
            shown = outer;
        }
    }

    private static void dispose(LevelScene scene) {
        try {
            if (scene.built()) {
                try {
                    show(scene, scene::leaveLevel);
                } finally {
                    scene.close();
                }
            }
        } finally {
            scene.closeAtmosphere();
        }
    }
}
