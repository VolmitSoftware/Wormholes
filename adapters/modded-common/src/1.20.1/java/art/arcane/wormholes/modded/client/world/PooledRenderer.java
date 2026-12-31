package art.arcane.wormholes.modded.client.world;

import art.arcane.wormholes.modded.mixin.client.SceneLevelRendererAccess;
import art.arcane.wormholes.modded.mixin.client.PortalLevelRendererAccess;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.PostChain;
import net.minecraft.client.renderer.RenderBuffers;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.Set;

/** A level renderer that goes from one level to the next, because vanilla leaks the native compile buffers of a closed one. */
final class PooledRenderer {
    private static final Deque<PooledRenderer> SPARE = new ArrayDeque<>();
    private static boolean loadingResources;

    private final LevelRenderer renderer;
    private ChunkRenderDispatcher parkedDispatcher;

    private PooledRenderer(LevelRenderer renderer) {
        this.renderer = renderer;
    }

    static PooledRenderer installed() {
        return new PooledRenderer(Minecraft.getInstance().levelRenderer);
    }

    /** A renderer without a level, ready to be given one. */
    static PooledRenderer take() {
        Minecraft minecraft = Minecraft.getInstance();
        PooledRenderer spare = SPARE.poll();
        PooledRenderer taken = spare == null ? new PooledRenderer(new LevelRenderer(minecraft, minecraft.getEntityRenderDispatcher(),
            minecraft.getBlockEntityRenderDispatcher(), new RenderBuffers())) : spare;
        taken.reattachDispatcher();
        loadResources(Set.of(taken.renderer));
        return taken;
    }

    /** {@code reloaded} got new resources from the game, and every other renderer needs its post chains made from them too. */
    static void resourcesReloaded(LevelRenderer reloaded) {
        if (loadingResources) {
            return;
        }
        for (PooledRenderer spare : SPARE) {
            if (spare.renderer == reloaded) {
                spare.dropPostChains();
            }
        }
        Set<LevelRenderer> others = Collections.newSetFromMap(new IdentityHashMap<>());
        others.add(Minecraft.getInstance().levelRenderer);
        for (LevelScene scene : SceneRegistry.SCENES.values()) {
            if (scene.built()) {
                others.add(scene.renderer());
            }
        }
        others.remove(reloaded);
        loadResources(others);
    }

    LevelRenderer renderer() {
        return renderer;
    }

    RenderBuffers buffers() {
        return ((PortalLevelRendererAccess) renderer).wormholes$renderBuffers();
    }

    /** Gives the compiled terrain to another object for the level. */
    void bindLevel(ClientLevel level) {
        ((SceneLevelRendererAccess) renderer).wormholes$level(level);
        ChunkRenderDispatcher dispatcher = renderer.getChunkRenderDispatcher();
        if (dispatcher != null) {
            dispatcher.setLevel(level);
        }
    }

    /**
     * Takes the renderer out of its level. {@code setLevel(null)} would dispose the chunk dispatcher with its buffers, so that is
     * detached before and points at {@code keep} meanwhile.
     */
    void park(ClientLevel keep) {
        SceneLevelRendererAccess access = (SceneLevelRendererAccess) renderer;
        ChunkRenderDispatcher dispatcher = renderer.getChunkRenderDispatcher();
        if (dispatcher != null) {
            dispatcher.blockUntilClear();
            access.wormholes$dispatcher(null);
        }
        parkedDispatcher = dispatcher;
        renderer.setLevel(null);
        access.wormholes$recentlyCompiled().clear();
        if (dispatcher != null && keep != null) {
            dispatcher.setLevel(keep);
        }
        dropPostChains();
        SPARE.push(this);
    }

    private void reattachDispatcher() {
        if (parkedDispatcher != null) {
            ((SceneLevelRendererAccess) renderer).wormholes$dispatcher(parkedDispatcher);
            parkedDispatcher = null;
        }
    }

    private void dropPostChains() {
        SceneLevelRendererAccess access = (SceneLevelRendererAccess) renderer;
        access.wormholes$deinitTransparency();
        PostChain outline = access.wormholes$entityEffect();
        if (outline != null) {
            outline.close();
            access.wormholes$entityEffect(null);
            access.wormholes$entityTarget(null);
        }
    }

    private static void loadResources(Set<LevelRenderer> renderers) {
        loadingResources = true;
        try {
            for (LevelRenderer renderer : renderers) {
                renderer.onResourceManagerReload(Minecraft.getInstance().getResourceManager());
            }
        } finally {
            loadingResources = false;
        }
    }
}
