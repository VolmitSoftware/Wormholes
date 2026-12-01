package art.arcane.optics.gravity;

import art.arcane.optics.math.Angles;
import art.arcane.optics.math.Vec3d;
import net.minecraft.SharedConstants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.junit.BeforeClass;

public abstract class GravityTestBase {
    private static boolean forgeRegistries;

    @BeforeClass
    public static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        createForgeRegistries();
        for (Block block : BuiltInRegistries.BLOCK) {
            for (BlockState state : block.getStateDefinition().getPossibleStates()) {
                if (Block.BLOCK_STATE_REGISTRY.getId(state) < 0) {
                    Block.BLOCK_STATE_REGISTRY.add(state);
                }
            }
        }
    }

    private static void createForgeRegistries() {
        synchronized (GravityTestBase.class) {
            if (forgeRegistries) {
                return;
            }
            forgeRegistries = true;
        }
        try {
            Class<?> setup = Class.forName("net.minecraftforge.registries.ForgeDeferredRegistriesSetup");
            Class<?> busGroup = Class.forName("net.minecraftforge.eventbus.api.bus.BusGroup");
            Object group = busGroup.getMethod("create", String.class).invoke(null, "optics-gravity-test-registries");
            setup.getMethod("setup", busGroup).invoke(null, group);
            Class.forName("net.minecraftforge.registries.RegistryManager").getMethod("postNewRegistryEvent").invoke(null);
        } catch (ClassNotFoundException notForge) {
            return;
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Unable to create Forge registries for tests", failure);
        }
    }

    protected static Vec3 lookVector(float yaw, float pitch) {
        Vec3d direction = Angles.direction(yaw, pitch);
        return new Vec3(direction.x(), direction.y(), direction.z());
    }
}
