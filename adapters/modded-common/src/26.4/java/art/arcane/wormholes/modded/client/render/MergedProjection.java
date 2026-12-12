package art.arcane.wormholes.modded.client.render;

import art.arcane.optics.aperture.ApertureCoating;
import art.arcane.optics.render.table.ProjectionCullTable;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.state.LightmapRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector4f;

import java.util.ArrayList;
import java.util.List;

/**
 * What a merged frame needs of one planned projection, gathered on the CPU before any pass: its row, its cameras, its
 * aperture, its cached solid and cutout sections, its translucent sections in draw order with their offsets from the
 * content camera, and its environment.
 */
final class MergedProjection {
    final int row;
    final int parentRow;
    final int depth;
    final PortalViewport viewport;
    final Matrix4f contentProjection;
    final Matrix4f contentView;
    final Matrix4f apertureProjection;
    final Matrix4f apertureView;
    final boolean reflected;
    final PortalGpuMesh aperture;
    final boolean shaped;
    final float feather;
    final ApertureCoating coating;
    /** Whether the aperture is a mirror, which decides how its coating weighs with the view angle. */
    final boolean mirror;
    final PortalEnvironmentRenderer environment;
    final LightmapRenderState light;
    final Vector4f fogColor;
    final CameraRenderState camera;
    /** Translucent sections the CPU kept and sorted far to near, as the per-projection frame draws them. */
    final List<SectionDraw> translucent = new ArrayList<>();
    /** The planes the vertex stage culls this row's sub-draws with, in camera-relative space. */
    final float[] cullPlanes = new float[ProjectionCullTable.ROW_FLOATS];
    /** Every section with solid or cutout geometry as cached for the projection's stream, culled in the vertex stage. */
    List<StableSection> stable = List.of();
    /** What the cached list belongs to and its version; the same pair means the same list. */
    Object stableSource;
    long stableVersion;
    PortalFeatureRenderer features;
    int skyLayer = -1;

    MergedProjection(int row, int parentRow, int depth, PortalViewport viewport, Matrix4f contentProjection, Matrix4f contentView,
                     Matrix4f apertureProjection, Matrix4f apertureView, boolean reflected, PortalGpuMesh aperture, boolean shaped,
                     float feather, ApertureCoating coating, boolean mirror, PortalEnvironmentRenderer environment, CameraRenderState camera) {
        this.row = row;
        this.parentRow = parentRow;
        this.depth = depth;
        this.viewport = viewport;
        this.contentProjection = contentProjection;
        this.contentView = contentView;
        this.apertureProjection = apertureProjection;
        this.apertureView = apertureView;
        this.reflected = reflected;
        this.aperture = aperture;
        this.shaped = shaped;
        this.feather = feather;
        this.coating = coating;
        this.mirror = mirror;
        this.environment = environment;
        this.light = environment.light();
        this.fogColor = new Vector4f(environment.fogData().color);
        this.camera = camera;
        ProjectionCullTable.keepAll(cullPlanes);
    }

    /**
     * The matrix whose planes bound what {@code viewport} shows of {@code camera}'s view: the frame projection cropped to
     * the viewport with a pixel of margin, times the view rotation, as {@link PortalViewport#frustum} builds the CPU
     * frustum it culls with.
     */
    static Matrix4f cullMatrix(PortalViewport viewport, CameraRenderState camera, Matrix4fc projection, int targetWidth, int targetHeight) {
        float left = Math.max(0, viewport.x() - 1);
        float bottom = Math.max(0, viewport.y() - 1);
        float right = Math.min(targetWidth, viewport.x() + viewport.width() + 1);
        float top = Math.min(targetHeight, viewport.y() + viewport.height() + 1);
        return new Matrix4f()
            .m00(targetWidth / (right - left)).m11(targetHeight / (top - bottom))
            .m30((targetWidth - right - left) / (right - left))
            .m31((targetHeight - top - bottom) / (top - bottom))
            .mul(projection).mul(camera.viewRotationMatrix);
    }

    void cache(Object source, long version, List<StableSection> sections) {
        stableSource = source;
        stableVersion = version;
        stable = sections;
    }

    boolean sky() {
        return environment.skybox();
    }

    /** Whether this projection draws entities, block entities or clouds, each of which needs a pass of its own. */
    boolean features() {
        return features != null && features.prepared() || environment.clouds();
    }

    /** One translucent section mesh, offset from the content camera as the per-projection draw's model offset is. */
    record SectionDraw(PortalGpuMesh mesh, float x, float y, float z) {
    }

    /** One cached section: its key and its solid and cutout meshes, either null when the section has none. */
    record StableSection(long key, PortalGpuMesh solid, PortalGpuMesh cutout) {
        PortalGpuMesh mesh(ChunkSectionLayer layer) {
            return layer == ChunkSectionLayer.SOLID ? solid : cutout;
        }
    }
}
