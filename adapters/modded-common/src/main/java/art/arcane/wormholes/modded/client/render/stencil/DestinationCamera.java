package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.wormholes.modded.client.ClientRenderAccess;
import art.arcane.wormholes.modded.mixin.client.SceneCameraAccess;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.Projection;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.attribute.EnvironmentAttributeProbe;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3fc;

/** The camera of a view. Its view can be mirrored, rolled and scaled, which the angles of a camera cannot express. */
final class DestinationCamera extends Camera {
    private final Matrix4f view = new Matrix4f();
    private final Matrix4f viewProjection = new Matrix4f();

    void place(ClientLevel level, Entity entity, Vec3 position, Matrix4fc view, Matrix4fc projection, Frustum frustum,
               EnvironmentAttributeProbe probe, boolean detached) {
        this.view.set(view);
        viewProjection.set(projection).mul(view);
        setLevel(level);
        setEntity(entity);
        setPosition(position);
        // The third row of the view points away from what the camera looks at.
        double x = -view.m02();
        double y = -view.m12();
        double z = -view.m22();
        setRotation((float) Math.toDegrees(Math.atan2(-x, z)), (float) Math.toDegrees(Math.atan2(-y, Math.hypot(x, z))));
        rotation().set(ViewTransforms.billboards(view));
        SceneCameraAccess access = (SceneCameraAccess) (Camera) this;
        if (view.determinant3x3() < 0.0F) {
            access.wormholes$left().negate();
        }
        access.wormholes$attributeProbe(probe);
        access.wormholes$frustum(frustum);
        access.wormholes$detached(detached);
        Camera main = ClientRenderAccess.mainCamera(Minecraft.getInstance());
        Projection lens = ((SceneCameraAccess) main).wormholes$projection();
        access.wormholes$projection().setupPerspective(lens.zNear(), lens.zFar(), lens.fov(), lens.width(), lens.height());
        access.wormholes$fov(main.getFov());
        access.wormholes$initialized(true);
    }

    @Override
    public Matrix4f getViewRotationMatrix(Matrix4f target) {
        return target.set(view);
    }

    @Override
    public Matrix4f getViewRotationProjectionMatrix(Matrix4f target) {
        return target.set(viewProjection);
    }

    @Override
    public Vector3fc panoramicForwards() {
        return forwardVector();
    }
}
