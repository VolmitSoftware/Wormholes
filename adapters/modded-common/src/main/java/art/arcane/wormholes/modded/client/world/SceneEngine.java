package art.arcane.wormholes.modded.client.world;

import art.arcane.wormholes.modded.client.ClientRenderAccess;
import art.arcane.wormholes.modded.mixin.client.ArrivalExtractorAccess;
import art.arcane.wormholes.modded.mixin.client.SceneCloudAccess;
import art.arcane.wormholes.modded.mixin.client.SceneExtractorAccess;
import art.arcane.wormholes.modded.mixin.client.SceneLevelRendererAccess;
import art.arcane.wormholes.modded.mixin.client.SceneMinecraftAccess;
import art.arcane.wormholes.modded.mixin.client.PreparedLevelAccess;
import com.mojang.blaze3d.pipeline.RenderTarget;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.extract.LevelExtractor;
import net.minecraft.client.renderer.state.level.LevelRenderState;

/** The renderer, extractor and render state of one level. */
public abstract class SceneEngine {
    private final ArrivalTerrain arrival = new ArrivalTerrain();
    private ClientLevel level;
    private LevelRenderer renderer;
    private LevelExtractor extractor;
    private LevelRenderState state;
    private int width;
    private int height;

    SceneEngine(ClientLevel level) {
        this.level = level;
    }

    public LevelRenderer renderer() {
        return renderer;
    }

    public LevelExtractor extractor() {
        return extractor;
    }

    public LevelRenderState state() {
        return state;
    }

    /** Matches the engine to {@code target}, whose size or identity can change between two frames. */
    public void fit(RenderTarget target) {
        if (target.width != width || target.height != height) {
            width = target.width;
            height = target.height;
            renderer.resize(width, height);
        }
        SceneSky.fit(renderer.skyRenderer(), target);
    }

    /** Points the engine at another render state for a while. The scene still owns its own. */
    public void lend(LevelRenderState next) {
        ((SceneLevelRendererAccess) renderer).wormholes$levelRenderState(next);
        ((SceneExtractorAccess) extractor).wormholes$levelRenderState(next);
    }

    public void adopt(LevelRenderState next) {
        lend(next);
        state = next;
    }

    /** Keeps the terrain compiled ahead of an arrival, which the next extract would otherwise throw away. */
    void keepGeometry() {
        ArrivalExtractorAccess access = (ArrivalExtractorAccess) extractor;
        access.wormholes$arrivalGeometryReset(false);
        access.wormholes$arrivalLevelReset(false);
    }

    /**
     * Runs the level reset and geometry invalidation the extractor still holds, in the order its next extract would. Sodium
     * replaces its terrain store there and waits on the fences of its staging uploads, so a resident renderer has to do it
     * before the arrival build uploads into the current submit, not at its first extract after the level swap.
     */
    void settle() {
        ArrivalExtractorAccess pending = (ArrivalExtractorAccess) extractor;
        if (pending.wormholes$arrivalLevelPending()) {
            renderer.resetLevelRenderData();
            pending.wormholes$arrivalLevelReset(false);
        }
        if (pending.wormholes$arrivalGeometryPending()) {
            Minecraft minecraft = Minecraft.getInstance();
            renderer.invalidateCompiledGeometry(level, minecraft.options, ClientRenderAccess.mainCamera(minecraft), minecraft.getBlockColors());
            pending.wormholes$arrivalGeometryReset(false);
        }
    }

    ArrivalTerrain arrival() {
        return arrival;
    }

    static void bindInstalled(ClientLevel level) {
        ((PreparedLevelAccess) level).wormholes$extractor(Minecraft.getInstance().levelExtractor);
    }

    static void rebuildInstalled() {
        Minecraft.getInstance().levelExtractor.allChanged();
    }

    static void installedSectionDirty(int x, int y, int z) {
        Minecraft.getInstance().levelExtractor.setSectionDirty(x, y, z);
    }

    /** Remembers the engine Minecraft uses now. Running the result puts it back. */
    static Runnable installed() {
        Minecraft minecraft = Minecraft.getInstance();
        LevelRenderer renderer = minecraft.levelRenderer;
        LevelExtractor extractor = minecraft.levelExtractor;
        return () -> install(renderer, extractor);
    }

    /** Remembers which extractor {@code level} reports its changes to. Running the result puts it back. */
    static Runnable registered(ClientLevel level) {
        LevelExtractor extractor = ((PreparedLevelAccess) level).wormholes$extractor();
        return () -> ((PreparedLevelAccess) level).wormholes$extractor(extractor);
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
        use(minecraft.levelRenderer, minecraft.levelExtractor, ClientRenderAccess.gameState(minecraft).levelRenderState, target.width, target.height);
    }

    void build() {
        Minecraft minecraft = Minecraft.getInstance();
        RenderTarget target = ClientRenderAccess.mainTarget(minecraft);
        LevelRenderer next = new LevelRenderer(minecraft.getEntityRenderDispatcher(), minecraft.getBlockEntityRenderDispatcher(),
            minecraft.getModelManager(), minecraft.getTextureManager(), minecraft.getAtlasManager(), minecraft.getShaderManager(),
            minecraft.gameRenderer, target.width, target.height);
        LevelRenderState fresh = new LevelRenderState();
        SceneLevelRendererAccess access = (SceneLevelRendererAccess) next;
        access.wormholes$levelRenderState(fresh);
        // Vanilla makes it in the first render, after the extract that needs it, so the first frame would have no sky.
        access.wormholes$skyRenderer(SceneSky.create(minecraft, target));
        ((SceneCloudAccess) next.cloudRenderer()).wormholes$texture(
            ((SceneCloudAccess) minecraft.levelRenderer.cloudRenderer()).wormholes$texture());
        use(next, new LevelExtractor(minecraft, fresh, next), fresh, target.width, target.height);
        ((PreparedLevelAccess) level).wormholes$extractor(extractor);
    }

    void use(LevelRenderer renderer, LevelExtractor extractor, LevelRenderState state, int width, int height) {
        this.renderer = renderer;
        this.extractor = extractor;
        this.state = state;
        this.width = width;
        this.height = height;
    }

    void enterLevel() {
        extractor.setLevel(level);
    }

    void leaveLevel() {
        extractor.setLevel(null);
    }

    void reload() {
        extractor.allChanged();
    }

    void install() {
        install(renderer, extractor);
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
        ((ArrivalExtractorAccess) extractor).wormholes$arrivalLevel(next);
        ((PreparedLevelAccess) next).wormholes$extractor(extractor);
        level = next;
        arrival.clear();
    }

    void endFrame() {
        renderer.endFrame();
    }

    void close() {
        PreparedLevelAccess access = (PreparedLevelAccess) level;
        if (access.wormholes$extractor() == extractor) {
            access.wormholes$extractor(new PreparedLevelExtractor(Minecraft.getInstance()));
        }
        renderer.close();
    }

    private static void install(LevelRenderer renderer, LevelExtractor extractor) {
        SceneMinecraftAccess access = (SceneMinecraftAccess) Minecraft.getInstance();
        access.wormholes$levelRenderer(renderer);
        access.wormholes$levelExtractor(extractor);
    }
}
