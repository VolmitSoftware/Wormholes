package art.arcane.wormholes.modded.mixin.client;

import net.minecraft.client.Camera;
import net.minecraft.client.renderer.Projection;
import net.minecraft.client.renderer.culling.Frustum;
import org.joml.Vector3f;
import net.minecraft.world.attribute.EnvironmentAttributeProbe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(Camera.class)
public interface ClientWorldCameraAccess {
    @Accessor("initialized")
    void wormholes$initialized(boolean initialized);

    @Accessor("projection")
    Projection wormholes$projection();

    @Accessor("fov")
    void wormholes$fov(float fov);

    @Accessor("detached")
    void wormholes$detached(boolean detached);

    @Accessor("cullFrustum")
    void wormholes$frustum(Frustum frustum);

    @Accessor("left")
    Vector3f wormholes$left();

    @Mutable
    @Accessor("attributeProbe")
    void wormholes$attributeProbe(EnvironmentAttributeProbe probe);
}
