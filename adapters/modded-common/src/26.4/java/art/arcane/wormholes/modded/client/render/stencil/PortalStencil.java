/*
 * Derived from Immersive Portals (https://github.com/iPortalTeam/ImmersivePortalsMod),
 * Copyright 2020 qouteall, licensed under the Apache License, Version 2.0.
 * Modified for Wormholes: the stencil state changes of RendererUsingStencil for the 26.x OpenGL backend, which leaves
 * stencil, clip distance and front face state to the caller.
 */
package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.wormholes.modded.client.render.WormholesRenderers;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.textures.GpuTexture;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL30C;

public final class PortalStencil {
    private static final int ALL_BITS = 0xFF;
    private static volatile GpuFormat depthFormat;

    private PortalStencil() {
    }

    public static GpuFormat mainDepthFormat(GpuFormat requested) {
        if (requested != GpuFormat.D32_FLOAT) {
            return requested;
        }
        GpuFormat format = depthFormat;
        if (format == null) {
            format = WormholesRenderers.device().stencilAttachment() ? GpuFormat.D32_FLOAT_S8_UINT : GpuFormat.D32_FLOAT;
            depthFormat = format;
        }
        return format;
    }

    public static boolean available(RenderTarget main) {
        GpuTexture depth = main.getDepthTexture();
        return depth != null && depth.getFormat().hasStencilAspect();
    }

    public static void mark(int outerReference) {
        GL11C.glEnable(GL11C.GL_STENCIL_TEST);
        GL11C.glStencilMask(ALL_BITS);
        GL11C.glStencilFunc(GL11C.GL_EQUAL, outerReference, ALL_BITS);
        GL11C.glStencilOp(GL11C.GL_KEEP, GL11C.GL_KEEP, GL11C.GL_INCR);
    }

    public static void limit(int reference) {
        GL11C.glEnable(GL11C.GL_STENCIL_TEST);
        GL11C.glStencilFunc(GL11C.GL_EQUAL, reference, ALL_BITS);
        GL11C.glStencilOp(GL11C.GL_KEEP, GL11C.GL_KEEP, GL11C.GL_KEEP);
    }

    public static void clamp(int maximum) {
        GL11C.glEnable(GL11C.GL_STENCIL_TEST);
        GL11C.glStencilMask(ALL_BITS);
        GL11C.glStencilFunc(GL11C.GL_LESS, maximum, ALL_BITS);
        GL11C.glStencilOp(GL11C.GL_KEEP, GL11C.GL_REPLACE, GL11C.GL_REPLACE);
    }

    public static void restore(int reference) {
        if (reference == 0) {
            GL11C.glStencilFunc(GL11C.GL_ALWAYS, 0, ALL_BITS);
            GL11C.glStencilOp(GL11C.GL_KEEP, GL11C.GL_KEEP, GL11C.GL_KEEP);
            GL11C.glDisable(GL11C.GL_STENCIL_TEST);
            return;
        }
        limit(reference);
    }

    public static void clipping(boolean enabled) {
        if (enabled) {
            GL11C.glEnable(GL30C.GL_CLIP_DISTANCE0);
        } else {
            GL11C.glDisable(GL30C.GL_CLIP_DISTANCE0);
        }
    }

    public static void mirrored(boolean mirrored) {
        GL11C.glFrontFace(mirrored ? GL11C.GL_CW : GL11C.GL_CCW);
    }
}
