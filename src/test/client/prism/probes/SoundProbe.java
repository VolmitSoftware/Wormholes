package prism.probes;

import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(SoundManager.class)
abstract class SoundProbe {
    @Inject(method = "play", at = @At("HEAD"))
    private void requested(SoundInstance sound, CallbackInfoReturnable<?> ci) {
        String id = sound.getIdentifier().toString();
        if (id.equals("minecraft:block.stone.break") && sound.getX() == 101.5 && sound.getZ() == 102.5) {
            prism.PortalWalk.stoneBroken = true;
        }
        if (id.startsWith("minecraft:block.")) {
            System.out.println("PRISMCHECK sound " + id + " at " + sound.getX() + " " + sound.getY() + " " + sound.getZ());
        }
    }
}
