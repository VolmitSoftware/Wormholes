package art.arcane.wormholes.modded.client.world;

import art.arcane.wormholes.modded.client.ClientRenderAccess;
import art.arcane.wormholes.modded.mixin.client.SceneMinecraftAccess;
import art.arcane.wormholes.modded.mixin.client.PreparedLevelAccess;
import com.mojang.blaze3d.pipeline.RenderTarget;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderBuffers;

/** The renderer of one level. */
public abstract class SceneEngine {
    private ClientLevel level;
    private PooledRenderer engine;
    private int width;
    private int height;

    SceneEngine(ClientLevel level) {
        this.level = level;
    }

    public LevelRenderer renderer() {
        return engine == null ? null : engine.renderer();
    }

    public RenderBuffers buffers() {
        return engine.buffers();
    }

    /** Matches the engine to {@code target}, whose size can change between two frames. */
    public void fit(RenderTarget target) {
        if (target.width != width || target.height != height) {
            width = target.width;
            height = target.height;
            engine.renderer().resize(width, height);
        }
    }

    static void bindInstalled(ClientLevel level) {
        ((PreparedLevelAccess) level).wormholes$extractor(Minecraft.getInstance().levelRenderer);
    }

    static void rebuildInstalled() {
        Minecraft.getInstance().levelRenderer.allChanged();
    }

    static void installedSectionDirty(int x, int y, int z) {
        Minecraft.getInstance().levelRenderer.setSectionDirty(x, y, z);
    }

    /** Remembers the renderer Minecraft uses now. Running the result puts it back. */
    static Runnable installed() {
        LevelRenderer renderer = Minecraft.getInstance().levelRenderer;
        DispatcherState dispatchers = DispatcherState.capture();
        return () -> {
            install(renderer);
            dispatchers.restore();
        };
    }

    /** Remembers which renderer {@code level} reports its changes to. Running the result puts it back. */
    static Runnable registered(ClientLevel level) {
        LevelRenderer renderer = ((PreparedLevelAccess) level).wormholes$extractor();
        return () -> ((PreparedLevelAccess) level).wormholes$extractor(renderer);
    }

    ClientLevel level() {
        return level;
    }

    boolean built() {
        return engine != null;
    }

    void wrapInstalled() {
        use(PooledRenderer.installed());
    }

    void build() {
        use(PooledRenderer.take());
        ((PreparedLevelAccess) level).wormholes$extractor(engine.renderer());
    }

    void enterLevel() {
        engine.renderer().setLevel(level);
    }

    void leaveLevel() {
        engine.park(SceneRegistry.main);
    }

    void reload() {
        engine.renderer().allChanged();
    }

    void install() {
        fit(ClientRenderAccess.mainTarget(Minecraft.getInstance()));
        install(engine.renderer());
    }

    /** Takes Minecraft's drawing over from {@code previous}. */
    void succeed(SceneEngine previous) {
        install();
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.getEntityRenderDispatcher().setLevel(level);
        minecraft.getBlockEntityRenderDispatcher().setLevel(level);
    }

    /** Hands the engine with its compiled terrain to another object for the level. */
    void move(ClientLevel next) {
        engine.bindLevel(next);
        ((PreparedLevelAccess) next).wormholes$extractor(engine.renderer());
        level = next;
    }

    void endFrame() {
        buffers().bufferSource().endBatch();
    }

    void close() {
        PreparedLevelAccess access = (PreparedLevelAccess) level;
        if (access.wormholes$extractor() == engine.renderer()) {
            access.wormholes$extractor(PreparedLevelExtractor.shared());
        }
    }

    private void use(PooledRenderer next) {
        RenderTarget target = ClientRenderAccess.mainTarget(Minecraft.getInstance());
        engine = next;
        width = target.width;
        height = target.height;
    }

    private static void install(LevelRenderer renderer) {
        ((SceneMinecraftAccess) Minecraft.getInstance()).wormholes$levelRenderer(renderer);
    }
}
