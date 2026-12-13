package art.arcane.wormholes.modded.mixin.client;

import net.irisshaders.iris.pipeline.programs.CompositeProgram;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.gen.Accessor;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.pipeline.CompositeRenderer$Pass", remap = false)
public interface IrisPortalCompositePassAccess {
    @Accessor("program")
    CompositeProgram wormholes$program();

    @Accessor("name")
    String wormholes$name();
}
