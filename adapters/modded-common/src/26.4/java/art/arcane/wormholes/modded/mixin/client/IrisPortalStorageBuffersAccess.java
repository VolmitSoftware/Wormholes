package art.arcane.wormholes.modded.mixin.client;

import net.irisshaders.iris.gl.buffer.ShaderStorageBufferHolder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.ArrayList;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.gl.buffer.ShaderStorageBufferHolder", remap = false)
public interface IrisPortalStorageBuffersAccess {
    @Accessor("ACTIVE")
    static ArrayList<ShaderStorageBufferHolder> wormholes$activeHolders() {
        throw new AssertionError();
    }
}
