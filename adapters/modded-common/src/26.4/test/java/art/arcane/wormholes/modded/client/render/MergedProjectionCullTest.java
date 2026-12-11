package art.arcane.wormholes.modded.client.render;

import art.arcane.optics.render.table.ProjectionCullTable;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.Test;

import java.util.SplittableRandom;

import static org.junit.Assert.assertTrue;

/**
 * The planes a merged row culls its sections with on the device keep every section the CPU frustum of the same
 * viewport keeps: random cameras, projections and aperture viewports, sections placed around the camera as the
 * renderer places them.
 */
public final class MergedProjectionCullTest {
    private static final int WIDTH = 1920;
    private static final int HEIGHT = 1080;

    @Test
    public void devicePlanesKeepEverySectionTheViewportFrustumKeeps() {
        SplittableRandom random = new SplittableRandom(7L);
        long kept = 0L;
        for (int view = 0; view < 300; view++) {
            CameraRenderState camera = new CameraRenderState();
            camera.pos = new Vec3(random.nextDouble(-1.0e6, 1.0e6), random.nextDouble(-64.0, 320.0), random.nextDouble(-1.0e6, 1.0e6));
            camera.viewRotationMatrix.identity().rotateX((float) random.nextDouble(-1.5, 1.5)).rotateY((float) random.nextDouble(-Math.PI, Math.PI));
            Matrix4f projection = new Matrix4f().setPerspective((float) Math.toRadians(random.nextDouble(30.0, 110.0)), (float) WIDTH / HEIGHT,
                0.05f, (float) random.nextDouble(64.0, 1024.0), random.nextBoolean());
            int x = random.nextInt(0, WIDTH - 2);
            int y = random.nextInt(0, HEIGHT - 2);
            PortalViewport viewport = new PortalViewport(x, y, random.nextInt(1, WIDTH - x), random.nextInt(1, HEIGHT - y));
            Frustum frustum = viewport.frustum(camera, projection, WIDTH, HEIGHT);
            float[] planes = new float[ProjectionCullTable.ROW_FLOATS];
            ProjectionCullTable.planes(MergedProjection.cullMatrix(viewport, camera, projection, WIDTH, HEIGHT).get(new float[16]), planes);
            int cameraX = (int) Math.floor(camera.pos.x / 16.0);
            int cameraY = (int) Math.floor(camera.pos.y / 16.0);
            int cameraZ = (int) Math.floor(camera.pos.z / 16.0);
            for (int section = 0; section < 400; section++) {
                int sectionX = (cameraX + random.nextInt(-20, 21)) << 4;
                int sectionY = (cameraY + random.nextInt(-8, 9)) << 4;
                int sectionZ = (cameraZ + random.nextInt(-20, 21)) << 4;
                if (!frustum.isVisible(new AABB(sectionX - 1, sectionY - 1, sectionZ - 1, sectionX + 17, sectionY + 17, sectionZ + 17))) {
                    continue;
                }
                kept++;
                float offsetX = (float) (sectionX - camera.pos.x);
                float offsetY = (float) (sectionY - camera.pos.y);
                float offsetZ = (float) (sectionZ - camera.pos.z);
                assertTrue("view " + view + " dropped a section the viewport frustum keeps", ProjectionCullTable.keeps(planes, offsetX - 1.0f, offsetY - 1.0f,
                    offsetZ - 1.0f, offsetX + 17.0f, offsetY + 17.0f, offsetZ + 17.0f));
            }
        }
        assertTrue("too few visible sections to mean anything: " + kept, kept > 1000L);
    }
}
