package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.ClientViewDebugEntry;
import net.minecraft.client.gui.components.debug.DebugScreenEntries;
import net.minecraft.client.gui.components.debug.DebugScreenEntry;
import net.minecraft.core.WritableRegistry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(DebugScreenEntries.class)
public abstract class DebugScreenEntriesMixin {
    @Inject(method = "bootstrap", at = @At("TAIL"))
    private static void wormholes$registerEntries(WritableRegistry<DebugScreenEntry> registry, CallbackInfo callback) {
        ClientViewDebugEntry.bootstrap(registry);
    }
}
