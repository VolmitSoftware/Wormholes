package art.arcane.wormholes.modded.mixin.client;

import net.minecraft.client.Camera;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.material.FogType;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(Camera.class)
public interface CameraPoseAccess {
    @Invoker("calculateFogType")
    FogType wormholes$calculateFogType();

    @Accessor("fogType")
    void wormholes$fogType(FogType type);

    @Invoker("setPosition")
    void wormholes$position(Vec3 position);

    @Invoker("setRotation")
    void wormholes$rotation(float yaw, float pitch);

    @Invoker("prepareCullFrustum")
    void wormholes$cullFrustum();
}
