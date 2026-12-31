package art.arcane.wormholes.modded.client.world;

import art.arcane.wormholes.modded.client.ClientRenderAccess;
import art.arcane.wormholes.modded.mixin.client.ArrivalExtractorAccess;
import art.arcane.wormholes.modded.mixin.client.SceneCloudAccess;
import art.arcane.wormholes.modded.mixin.client.SceneLevelRendererAccess;
import art.arcane.wormholes.modded.mixin.client.SceneMinecraftAccess;
import art.arcane.wormholes.modded.mixin.client.PreparedLevelAccess;
import com.mojang.blaze3d.pipeline.RenderTarget;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.state.level.LevelRenderState;

/** The renderer and render state of one level. */
public abstract class SceneEngine {
    private final ArrivalTerrain arrival = new ArrivalTerrain();
    private ClientLevel level;
    private LevelRenderer renderer;
    private LevelRenderState state;
    private int width;
    private int height;

    SceneEngine(ClientLevel level) {
        this.level = level;
    }

    public LevelRenderer renderer() {
        return renderer;
    }

    public LevelRenderState state() {
        return state;
    }

    /** Matches the engine to {@code target}, whose size can change between two frames. */
    public void fit(RenderTarget target) {
        if (target.width != width || target.height != height) {
            width = target.width;
            height = target.height;
            renderer.resize(width, height);
        }
    }

    /** Points the engine at another render state for a while. The scene still owns its own. */
    public void lend(LevelRenderState next) {
        ((SceneLevelRendererAccess) renderer).wormholes$levelRenderState(next);
    }

    public void adopt(LevelRenderState next) {
        lend(next);
        state = next;
    }

    ArrivalTerrain arrival() {
        return arrival;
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
        return () -> install(renderer);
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
        return renderer != null;
    }

    void wrapInstalled() {
        Minecraft minecraft = Minecraft.getInstance();
        RenderTarget target = ClientRenderAccess.mainTarget(minecraft);
        use(minecraft.levelRenderer, ClientRenderAccess.gameState(minecraft).levelRenderState, target.width, target.height);
    }

    void build() {
        Minecraft minecraft = Minecraft.getInstance();
        RenderTarget target = ClientRenderAccess.mainTarget(minecraft);
        LevelRenderer next = new LevelRenderer(minecraft, minecraft.getEntityRenderDispatcher(), minecraft.getBlockEntityRenderDispatcher(),
            minecraft.renderBuffers(), ClientRenderAccess.gameState(minecraft), minecraft.gameRenderer.getFeatureRenderDispatcher());
        LevelRenderState fresh = new LevelRenderState();
        ((SceneLevelRendererAccess) next).wormholes$levelRenderState(fresh);
        next.onResourceManagerReload(minecraft.getResourceManager());
        next.resize(target.width, target.height);
        ((SceneCloudAccess) next.getCloudRenderer()).wormholes$texture(
            ((SceneCloudAccess) minecraft.levelRenderer.getCloudRenderer()).wormholes$texture());
        use(next, fresh, target.width, target.height);
        PreparedLevelAccess access = (PreparedLevelAccess) level;
        if (access.wormholes$extractor() instanceof PreparedLevelExtractor placeholder) {
            placeholder.close();
        }
        access.wormholes$extractor(next);
    }

    void use(LevelRenderer renderer, LevelRenderState state, int width, int height) {
        this.renderer = renderer;
        this.state = state;
        this.width = width;
        this.height = height;
    }

    void enterLevel() {
        renderer.setLevel(level);
    }

    void leaveLevel() {
        renderer.setLevel(null);
    }

    void reload() {
        renderer.allChanged();
    }

    void install() {
        install(renderer);
    }

    /** Takes Minecraft's drawing over from {@code previous}, including the game's own render state, which every frame is made of. */
    void succeed(SceneEngine previous) {
        LevelRenderState main = previous.state;
        previous.adopt(state);
        adopt(main);
        install();
    }

    /** Hands the engine with its compiled terrain to another object for the level. */
    void move(ClientLevel next) {
        ((ArrivalExtractorAccess) renderer).wormholes$arrivalLevel(next);
        ((PreparedLevelAccess) next).wormholes$extractor(renderer);
        level = next;
    }

    void endFrame() {
        renderer.endFrame();
    }

    void close() {
        PreparedLevelAccess access = (PreparedLevelAccess) level;
        if (access.wormholes$extractor() == renderer) {
            access.wormholes$extractor(new PreparedLevelExtractor(Minecraft.getInstance()));
        }
        renderer.close();
    }

    private static void install(LevelRenderer renderer) {
        ((SceneMinecraftAccess) Minecraft.getInstance()).wormholes$levelRenderer(renderer);
    }
}
