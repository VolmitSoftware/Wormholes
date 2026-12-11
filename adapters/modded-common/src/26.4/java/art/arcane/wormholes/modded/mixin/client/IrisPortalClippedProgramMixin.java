/*
 * Derived from Immersive Portals (https://github.com/iPortalTeam/ImmersivePortalsMod),
 * Copyright 2020 qouteall, licensed under the Apache License, Version 2.0.
 * Modified for Wormholes: MixinIrisSodiumShader binding the clip uniform of every Iris world program and enabling only that
 * program's clip distance while a portal layer draws.
 */
package art.arcane.wormholes.modded.mixin.client;

import art.arcane.wormholes.modded.client.render.iris.IrisClipPrograms;
import net.irisshaders.iris.samplers.ProgramSamplers;
import net.irisshaders.iris.uniforms.buffer.DrawUniforms;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.opengl.GlShaderBindings", remap = false)
public abstract class IrisPortalClippedProgramMixin {
    @Shadow
    @Final
    public int program;

    @Unique
    private IrisClipPrograms.DistantBinding wormholes$clipping;

    @Inject(method = "bind", at = @At("RETURN"))
    private void wormholes$clip(ProgramSamplers resources, DrawUniforms uniforms, CallbackInfo callback) {
        if (wormholes$clipping == null) {
            wormholes$clipping = IrisClipPrograms.bindDistant(program);
        }
        IrisClipPrograms.apply(wormholes$clipping);
    }
}
