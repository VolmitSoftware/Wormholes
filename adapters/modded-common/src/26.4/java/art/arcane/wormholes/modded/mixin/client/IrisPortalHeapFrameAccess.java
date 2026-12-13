package art.arcane.wormholes.modded.mixin.client;

import net.irisshaders.iris.vulkan.VulkanSamplerHeap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.gen.Invoker;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.vulkan.VulkanSamplerHeap$Frame", remap = false)
public interface IrisPortalHeapFrameAccess {
    @Invoker("<init>")
    static VulkanSamplerHeap.Frame wormholes$create(VulkanSamplerHeap heap, long set) {
        throw new AssertionError();
    }

    @Invoker("begin")
    void wormholes$begin(long submission);
}
