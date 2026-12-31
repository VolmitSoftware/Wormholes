package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.optics.math.Vec3d;
import art.arcane.wormholes.modded.client.ClientRenderAccess;
import art.arcane.wormholes.modded.client.render.ClientPortalRenderer;
import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.culling.Frustum;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;

/** The openings one frame claims, selects and has open. */
final class ViewFrame {
    static final int MAX_DEPTH = 8;
    static final int MAX_VIEWS = 12;
    private static final double CHUNK_BLOCKS = 16.0D;
    private static final long RETRY_MILLIS = 5000L;
    private static final Logger LOGGER = LogUtils.getLogger();

    private final ViewNesting nesting;
    private final Matrix4f projection = new Matrix4f();
    private final List<PortalView> claimed = new ArrayList<>();
    private final List<PortalView> open = new ArrayList<>();
    private final List<PortalViewSelection.Camera> cameras = new ArrayList<>();
    // An outer level walks its own list while the levels below it fill theirs.
    private final List<List<PortalView>> selected = new ArrayList<>();
    private PortalViews views;
    private ClientLevel home;
    private Vec3d eye;
    private int preparedViews;
    private long skippedViews;
    private boolean deferred;

    ViewFrame(ViewNesting nesting) {
        this.nesting = nesting;
        for (int depth = 0; depth <= MAX_DEPTH; depth++) {
            selected.add(new ArrayList<>());
        }
    }

    void reset() {
        claimed.clear();
        open.clear();
        cameras.clear();
        for (List<PortalView> level : selected) {
            level.clear();
        }
        views = null;
        home = null;
        eye = null;
        preparedViews = 0;
        deferred = false;
    }

    void begin(ClientLevel home, PortalViews views, Vec3d eye) {
        this.home = home;
        this.views = views;
        this.eye = eye;
    }

    /** Claims the openings of {@code level}, which the streamed meshes then leave out. */
    void claim(ClientLevel level, long now) {
        for (PortalView view : views.current()) {
            if (view.kind() != PortalView.Kind.CROSSING && view.source() == level && view.renderable(home, eye, now)) {
                claimed.add(view);
            }
        }
    }

    Matrix4f projection() {
        return projection;
    }

    ClientLevel home() {
        return home;
    }

    Vec3d eye() {
        return eye;
    }

    ViewNesting nesting() {
        return nesting;
    }

    /** Whether a shader pack draws the views of this frame after the level instead of inside its main pass. */
    boolean deferred() {
        return deferred;
    }

    void deferred(boolean deferred) {
        this.deferred = deferred;
    }

    List<PortalView> claimed() {
        return claimed;
    }

    /** Collects the visible openings of the current depth, nearest first, into the list that depth keeps. */
    List<PortalView> select(ClientLevel level, PortalViewSelection.Camera camera) {
        List<PortalView> visible = selected.get(nesting.depth());
        visible.clear();
        long now = System.currentTimeMillis();
        double range = Minecraft.getInstance().options.getEffectiveRenderDistance() * CHUNK_BLOCKS;
        List<PortalView> children = open.isEmpty() ? List.of() : views.children(open.getLast());
        PortalViewSelection.collect(children, views.current(),
            new PortalViewSelection.Options(level, nesting.depth(), recursionCeiling(), range, view -> view.renderable(home, eye, now)),
            camera, visible);
        return visible;
    }

    boolean canEnter(PortalView view) {
        return nesting.canEnter(Math.min(view.recursion(), recursionCeiling()));
    }

    /** The deepest level the open views allow. */
    int recursionCeiling() {
        int ceiling = MAX_DEPTH;
        for (PortalView view : open) {
            ceiling = Math.min(ceiling, view.recursion());
        }
        return ceiling;
    }

    void push(PortalView view, PortalViewSelection.Camera through) {
        open.add(view);
        cameras.add(through);
    }

    void pop() {
        open.removeLast();
        cameras.removeLast();
    }

    PortalViewSelection.Camera selection() {
        return cameras.getLast();
    }

    PortalViewSelection.Camera camera(Vec3d eye, Matrix4fc view, Frustum frustum) {
        PortalViewSelection.Camera parent = cameras.isEmpty() ? null : cameras.getLast();
        return new PortalViewSelection.Camera(eye, view, projection, frustum,
            parent == null ? PortalViewSelection.Window.FULL : parent.window(), parent == null ? null : parent.exit(),
            ClientRenderAccess.zeroToOneDepth());
    }

    int parentStreamKey() {
        return open.isEmpty() ? 0 : views.streamKey(open.getLast());
    }

    boolean nestedMeshes() {
        int parent = parentStreamKey();
        return parent != 0 && ClientPortalRenderer.instance().nestedViews(parent, home, nesting.depth(), recursionCeiling());
    }

    boolean claims(ApertureDescriptor geometry) {
        return PortalSurface.claimed(claimed, geometry);
    }

    boolean claimsChild(int streamKey) {
        if (open.isEmpty()) {
            return false;
        }
        for (PortalView view : selected.get(nesting.depth())) {
            if (views.streamKey(view) == streamKey) {
                return true;
            }
        }
        return false;
    }

    void preparedViews(int count) {
        preparedViews = Math.clamp(count, 0, MAX_VIEWS);
    }

    int preparationBudget() {
        return MAX_VIEWS - preparedViews;
    }

    /** Leaves a view that failed alone for a while. */
    void failed(PortalView view, RuntimeException failure) {
        view.failed(System.currentTimeMillis() + RETRY_MILLIS);
        LOGGER.error("Unable to render the {} portal view into {}", view.kind(), view.destination().dimension(), failure);
    }

    void skip() {
        skippedViews++;
    }

    /** Views left out since the start of the game. */
    long skippedViews() {
        return skippedViews;
    }
}
