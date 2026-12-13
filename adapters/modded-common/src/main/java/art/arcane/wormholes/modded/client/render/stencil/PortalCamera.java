/*
 * Derived from Immersive Portals (https://github.com/iPortalTeam/ImmersivePortalsMod),
 * Copyright 2020 qouteall, licensed under the Apache License, Version 2.0.
 * Modified for Wormholes: the per-layer camera of MyGameRenderer as a 26.x Camera whose view rotation may roll or reflect.
 */
package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.wormholes.modded.client.CameraOrientationAccess;
import art.arcane.wormholes.modded.client.ClientRenderAccess;
import art.arcane.wormholes.modded.mixin.client.ClientWorldCameraAccess;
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

final class PortalCamera extends Camera {
    private final Matrix4f view = new Matrix4f();
    private final Matrix4f projection = new Matrix4f();

    void place(ClientLevel level, Entity entity, Vec3 position, Matrix4fc view, Matrix4fc projection, Frustum frustum,
               EnvironmentAttributeProbe probe, boolean detached) {
        this.view.set(view);
        this.projection.set(projection);
        setLevel(level);
        setEntity(entity);
        setPosition(position);
        double pitch = Math.atan2(view.m12(), Math.hypot(view.m02(), view.m22()));
        double yaw = Math.atan2(view.m02(), -view.m22());
        setRotation((float) Math.toDegrees(yaw), (float) Math.toDegrees(pitch));
        ((CameraOrientationAccess) (Camera) this).wormholes$orientation(PortalLayerMath.orientation(view));

        ClientWorldCameraAccess camera = (ClientWorldCameraAccess) (Camera) this;
        if (view.determinant3x3() < 0.0F) {
            camera.wormholes$left().negate();
        }
        camera.wormholes$attributeProbe(probe);
        camera.wormholes$frustum(frustum);
        camera.wormholes$detached(detached);
        // Vanilla's near-plane fog samples and shader integrations read the camera's own projection.
        Camera outer = ClientRenderAccess.mainCamera(Minecraft.getInstance());
        Projection lens = ((ClientWorldCameraAccess) outer).wormholes$projection();
        camera.wormholes$projection().setupPerspective(lens.zNear(), lens.zFar(), lens.fov(), lens.width(), lens.height());
        camera.wormholes$fov(outer.getFov());
        camera.wormholes$initialized(true);
    }

    @Override
    public Matrix4f getViewRotationMatrix(Matrix4f dest) {
        return dest.set(view);
    }

    @Override
    public Matrix4f getViewRotationProjectionMatrix(Matrix4f dest) {
        return dest.set(projection).mul(view);
    }

    @Override
    public Vector3fc panoramicForwards() {
        return forwardVector();
    }
}
