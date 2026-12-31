package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.wormholes.modded.mixin.client.CameraPoseAccess;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;

/** The camera of a view. Its view can be mirrored, rolled and scaled, which the angles of a camera cannot express. */
final class DestinationCamera extends Camera {
    private static final float HALF_TURN = (float) Math.PI;

    private ClientLevel level;
    private Entity entity;
    private Vec3 fogSample = Vec3.ZERO;
    private boolean detached;

    /** Fog is taken at {@code fogSample}: the eye can sit inside a block the opening does not look through. */
    void place(ClientLevel level, Entity entity, Vec3 position, Vec3 fogSample, Matrix4fc view, boolean detached) {
        this.level = level;
        this.entity = entity;
        this.fogSample = fogSample;
        this.detached = detached;
        ((CameraPoseAccess) (Camera) this).wormholes$level(level);
        setPosition(position);
        // The third row of the view points away from what the camera looks at.
        double x = -view.m02();
        double y = -view.m12();
        double z = -view.m22();
        setRotation((float) Math.toDegrees(Math.atan2(-x, z)), (float) Math.toDegrees(Math.atan2(-y, Math.hypot(x, z))));
        // Cameras of this version look along +Z of their orientation.
        Quaternionf orientation = rotation().set(ViewTransforms.billboards(view)).rotateY(HALF_TURN);
        getLookVector().set(0.0F, 0.0F, 1.0F).rotate(orientation);
        getUpVector().set(0.0F, 1.0F, 0.0F).rotate(orientation);
        getLeftVector().set(view.determinant3x3() < 0.0F ? -1.0F : 1.0F, 0.0F, 0.0F).rotate(orientation);
    }

    @Override
    public Entity getEntity() {
        return entity;
    }

    @Override
    public boolean isInitialized() {
        return true;
    }

    @Override
    public boolean isDetached() {
        return detached;
    }

    @Override
    public FogType getFluidInCamera() {
        BlockPos position = BlockPos.containing(fogSample);
        FluidState fluid = level.getFluidState(position);
        double surface = position.getY() + fluid.getHeight(level, position);
        if (fluid.is(FluidTags.WATER) && fogSample.y < surface) {
            return FogType.WATER;
        }
        if (fluid.is(FluidTags.LAVA)) {
            return fogSample.y <= surface ? FogType.LAVA : FogType.NONE;
        }
        return level.getBlockState(position).is(Blocks.POWDER_SNOW) ? FogType.POWDER_SNOW : FogType.NONE;
    }
}
