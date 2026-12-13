package art.arcane.wormholes.modded.mixin.client;

import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import net.irisshaders.iris.mixin.VulkanCommandEncoderAccessor;
import net.irisshaders.iris.samplers.VulkanHeapLayout;
import net.irisshaders.iris.vulkan.VulkanCommandBridge;
import net.irisshaders.iris.vulkan.VulkanSamplerHeap;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK12;
import org.lwjgl.vulkan.VkDescriptorPoolCreateInfo;
import org.lwjgl.vulkan.VkDescriptorPoolSize;
import org.lwjgl.vulkan.VkDescriptorSetAllocateInfo;
import org.lwjgl.vulkan.VkDevice;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * One descriptor set per frame a pipeline begins, not per submission. Iris keeps one set of its pipeline-wide descriptors
 * (frame uniforms, storage buffers and images, sampled targets) per submission and rewrites it whenever a frame begins;
 * the sets are bound update-after-bind, so the GPU reads them as last written. Pack-shaded views run several frames of
 * one dimension pipeline in one submission, and each would read the descriptors of the frame begun last: its camera
 * matrices, its shadow matrices, its targets. The second and later frames begun in a submission get sets of their own,
 * kept in the same ring of three submissions as Iris's.
 */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.vulkan.VulkanSamplerHeap", remap = false)
public abstract class IrisPortalFrameHeapMixin {
    @Unique
    private static final int[] WORMHOLES$TYPES = {VK10.VK_DESCRIPTOR_TYPE_SAMPLER, VK10.VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE,
        VK10.VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, VK10.VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER, VK10.VK_DESCRIPTOR_TYPE_STORAGE_IMAGE};
    /** Iris's constructor pool and set layout write this count as a literal 15; the constant holds the same value. */
    @Shadow
    @Final
    private static int FRAME_UNIFORM_COUNT;

    @Shadow
    @Final
    private VkDevice device;
    @Shadow
    @Final
    private VulkanHeapLayout layout;
    @Shadow
    @Final
    private VulkanSamplerHeap.Frame[] frames;
    @Shadow
    private long setLayout;

    @Unique
    private long wormholes$submission = -1L;
    @Unique
    private int wormholes$slot;
    @Unique
    private final List<VulkanSamplerHeap.Frame[]> wormholes$slots = new ArrayList<>();
    @Unique
    private final List<Long> wormholes$pools = new ArrayList<>();

    @Inject(method = "beginFrame", at = @At("HEAD"))
    private void wormholes$beginFrame(GpuBufferSlice uniforms, CallbackInfo callback) {
        long submission = wormholes$currentSubmission();
        if (submission == wormholes$submission) {
            wormholes$slot++;
        } else {
            wormholes$submission = submission;
            wormholes$slot = 0;
        }
    }

    @Inject(method = "frame", at = @At("HEAD"), cancellable = true)
    private void wormholes$frame(CallbackInfoReturnable<VulkanSamplerHeap.Frame> callback) {
        long submission = wormholes$currentSubmission();
        if (submission != wormholes$submission) {
            // a submission ended inside a frame: the frame continues in the first set of the new one
            wormholes$submission = submission;
            wormholes$slot = 0;
        }
        if (wormholes$slot == 0) {
            return;
        }
        while (wormholes$slots.size() < wormholes$slot) {
            wormholes$slots.add(wormholes$allocate());
        }
        VulkanSamplerHeap.Frame frame = wormholes$slots.get(wormholes$slot - 1)[Math.floorMod(submission, frames.length)];
        ((IrisPortalHeapFrameAccess) frame).wormholes$begin(submission);
        callback.setReturnValue(frame);
    }

    @Inject(method = "close", at = @At("HEAD"))
    private void wormholes$close(CallbackInfo callback) {
        for (long pool : wormholes$pools) {
            VK10.vkDestroyDescriptorPool(device, pool, null);
        }
        wormholes$pools.clear();
        wormholes$slots.clear();
    }

    @Unique
    private static long wormholes$currentSubmission() {
        return ((VulkanCommandEncoderAccessor) VulkanCommandBridge.encoder()).iris$getCurrentSubmitIndex();
    }

    /** A ring of sets like Iris's own, from a pool sized as Iris sizes its pool. */
    @Unique
    private VulkanSamplerHeap.Frame[] wormholes$allocate() {
        int ring = frames.length;
        int[] counts = {layout.samplers(), layout.images(), layout.buffers(), FRAME_UNIFORM_COUNT,layout.storageImages()};
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkDescriptorPoolSize.Buffer sizes = VkDescriptorPoolSize.calloc(layout.storageImages() == 0 ? WORMHOLES$TYPES.length - 1
                : WORMHOLES$TYPES.length, stack);
            for (int index = 0; index < sizes.capacity(); index++) {
                sizes.get(index).type(WORMHOLES$TYPES[index]).descriptorCount(counts[index] * ring);
            }
            LongBuffer handle = stack.mallocLong(1);
            int created = VK10.vkCreateDescriptorPool(device, VkDescriptorPoolCreateInfo.calloc(stack).sType$Default()
                .flags(VK12.VK_DESCRIPTOR_POOL_CREATE_UPDATE_AFTER_BIND_BIT).maxSets(ring).pPoolSizes(sizes), null, handle);
            if (created != VK10.VK_SUCCESS) {
                throw new IllegalStateException("Could not create a descriptor pool for a pack view frame: " + created);
            }
            long pool = handle.get(0);
            wormholes$pools.add(pool);
            LongBuffer layouts = stack.mallocLong(ring);
            for (int index = 0; index < ring; index++) {
                layouts.put(index, setLayout);
            }
            LongBuffer sets = stack.mallocLong(ring);
            int allocated = VK10.vkAllocateDescriptorSets(device, VkDescriptorSetAllocateInfo.calloc(stack).sType$Default().descriptorPool(pool)
                .pSetLayouts(layouts), sets);
            if (allocated != VK10.VK_SUCCESS) {
                throw new IllegalStateException("Could not allocate descriptor sets for a pack view frame: " + allocated);
            }
            VulkanSamplerHeap.Frame[] slot = new VulkanSamplerHeap.Frame[ring];
            for (int index = 0; index < ring; index++) {
                slot[index] = IrisPortalHeapFrameAccess.wormholes$create((VulkanSamplerHeap) (Object) this, sets.get(index));
            }
            return slot;
        }
    }
}
