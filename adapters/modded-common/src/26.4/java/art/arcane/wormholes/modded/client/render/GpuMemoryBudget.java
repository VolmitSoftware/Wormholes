package art.arcane.wormholes.modded.client.render;

import art.arcane.wormholes.modded.mixin.client.FrontendDeviceAccess;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.backend.api.GpuDeviceBackend;
import com.mojang.renderpearl.backend.vulkan.VulkanDevice;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.vma.Vma;
import org.lwjgl.util.vma.VmaBudget;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkPhysicalDeviceMemoryProperties;

/**
 * What the device's allocator reports for the device-local heaps the view meshes live in: bytes in use and bytes the
 * process may use. The Vulkan allocator reports it; OpenGL reports nothing, and there only a failed allocation tells.
 */
record GpuMemoryBudget(long usage, long budget) {
    /** Over budget: {@link #usage} exceeds {@link #budget}. */
    boolean exceeded() {
        return usage > budget;
    }

    /** The device's report, or null where the device reports none. */
    static GpuMemoryBudget device() {
        if (!RenderSystem.isOnRenderThread()) {
            return null;
        }
        GpuDevice device;
        try {
            device = RenderSystem.getDevice();
        } catch (IllegalStateException uninitialized) {
            return null;
        }
        if (!(device instanceof FrontendDeviceAccess frontend)) {
            return null;
        }
        GpuDeviceBackend backend = frontend.wormholes$backend();
        if (!(backend instanceof VulkanDevice vulkan)) {
            return null;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            PointerBuffer properties = stack.mallocPointer(1);
            Vma.vmaGetMemoryProperties(vulkan.vma(), properties);
            VkPhysicalDeviceMemoryProperties memory = VkPhysicalDeviceMemoryProperties.create(properties.get(0));
            VmaBudget.Buffer budgets = VmaBudget.calloc(VK10.VK_MAX_MEMORY_HEAPS, stack);
            Vma.vmaGetHeapBudgets(vulkan.vma(), budgets);
            long usage = 0L;
            long budget = 0L;
            for (int heap = 0; heap < memory.memoryHeapCount(); heap++) {
                if ((memory.memoryHeaps(heap).flags() & VK10.VK_MEMORY_HEAP_DEVICE_LOCAL_BIT) != 0) {
                    usage += budgets.get(heap).usage();
                    budget += budgets.get(heap).budget();
                }
            }
            return budget <= 0L ? null : new GpuMemoryBudget(usage, budget);
        }
    }
}
