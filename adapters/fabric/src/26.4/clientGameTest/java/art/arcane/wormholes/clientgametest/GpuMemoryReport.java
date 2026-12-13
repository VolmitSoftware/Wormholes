package art.arcane.wormholes.clientgametest;

import art.arcane.wormholes.modded.mixin.client.FrontendDeviceAccess;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.backend.vulkan.VulkanDevice;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.vma.Vma;
import org.lwjgl.util.vma.VmaBudget;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkMemoryHeap;
import org.lwjgl.vulkan.VkPhysicalDeviceMemoryProperties;

/** Every memory heap the Vulkan device reports, with the allocator's budget and usage of each; render thread only. */
final class GpuMemoryReport {
    private GpuMemoryReport() {
    }

    static JsonObject read() {
        JsonObject report = new JsonObject();
        GpuDevice device = RenderSystem.getDevice();
        if (!(device instanceof FrontendDeviceAccess frontend) || !(frontend.wormholes$backend() instanceof VulkanDevice vulkan)) {
            report.addProperty("backend", "not vulkan");
            return report;
        }
        report.addProperty("backend", "vulkan");
        JsonArray heaps = new JsonArray();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            PointerBuffer properties = stack.mallocPointer(1);
            Vma.vmaGetMemoryProperties(vulkan.vma(), properties);
            VkPhysicalDeviceMemoryProperties memory = VkPhysicalDeviceMemoryProperties.create(properties.get(0));
            VmaBudget.Buffer budgets = VmaBudget.calloc(VK10.VK_MAX_MEMORY_HEAPS, stack);
            Vma.vmaGetHeapBudgets(vulkan.vma(), budgets);
            for (int index = 0; index < memory.memoryHeapCount(); index++) {
                VkMemoryHeap heap = memory.memoryHeaps(index);
                VmaBudget budget = budgets.get(index);
                JsonObject entry = new JsonObject();
                entry.addProperty("heap", index);
                entry.addProperty("deviceLocal", (heap.flags() & VK10.VK_MEMORY_HEAP_DEVICE_LOCAL_BIT) != 0);
                entry.addProperty("size", heap.size());
                entry.addProperty("budget", budget.budget());
                entry.addProperty("usage", budget.usage());
                entry.addProperty("blockBytes", budget.statistics().blockBytes());
                entry.addProperty("allocationBytes", budget.statistics().allocationBytes());
                heaps.add(entry);
            }
        }
        report.add("heaps", heaps);
        return report;
    }
}
