package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.optics.aperture.ApertureCoating;
import art.arcane.optics.render.ViewResolution;
import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.client.render.ClientPortalRenderer;
import art.arcane.wormholes.modded.client.render.PackRenderRegion;
import art.arcane.wormholes.modded.client.render.PortalDepthCopy;
import art.arcane.wormholes.modded.client.render.iris.IrisViewTarget;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import org.joml.Matrix4fc;
import org.joml.Vector4fc;

/**
 * Puts views together that a shader pack drew over the whole main target. The image of every level is saved, one per depth,
 * and receives the views seen from it through its own stencil. A view behind a small opening is drawn into a smaller target.
 */
final class LayerCompositor implements AutoCloseable {
    private final TextureTarget[] images;
    private final LayerRegion[] captured;
    private final LayerRegion[] marks;
    // The stencil value around the mark in each image; the mark itself is one higher.
    private final int[] bases;
    private final PortalDepthCopy depthCopy = new PortalDepthCopy();
    private TextureTarget scaled;

    LayerCompositor(int maxDepth) {
        images = new TextureTarget[maxDepth + 1];
        captured = new LayerRegion[maxDepth + 1];
        marks = new LayerRegion[maxDepth + 1];
        bases = new int[maxDepth + 1];
    }

    /** Saves the level the main target shows. A level inside an opening is only seen through the mark of that opening. */
    void capture(RenderTarget main, int depth) {
        TextureTarget image = image(main, depth);
        LayerRegion region = depth == 0 ? new LayerRegion(0, 0, main.width, main.height)
            : marks[depth - 1].sampled(images[depth - 1].width, images[depth - 1].height, main.width, main.height);
        copyColor(main, image, region);
        ClientPortalRenderer portals = ClientPortalRenderer.instance();
        PackRenderRegion drawn = portals.packRegion();
        if (drawn.identity()) {
            copyDepth(main, image, region);
        } else {
            // The marks and the depth of the openings have full size, also when the pack draws its scene smaller.
            portals.resamplePackDepth(drawn, main.getDepthTextureView(), image);
        }
        captured[depth] = region;
    }

    void forget(int depth) {
        captured[depth] = null;
    }

    /** Marks the visible part of an opening in the image of its level and writes the depth of the opening there. */
    void mark(int depth, Aperture aperture, Matrix4fc projection, Vector4fc clipPlane, PortalViewSelection.Window window) {
        TextureTarget image = images[depth];
        marks[depth] = captured[depth].mark(window, image.width, image.height);
        bases[depth] = depth == 0 ? resetStencil(image, null, 0) : resetStencil(image, images[depth - 1], bases[depth - 1]);
        try (ViewPasses.Lens lens = ViewPasses.lens(projection, clipPlane)) {
            ApertureStencil.open(bases[depth]);
            ViewPasses.mask(image, aperture, true, marks[depth]);
        } finally {
            ApertureStencil.leave(0);
        }
    }

    /** The target the next view of the level {@code outer} is drawn into. */
    RenderTarget beginView(int outer, RenderTarget main, PortalView view, PortalViewSelection.Window window) {
        if (outer != 0 || !view.smallOpening(window)) {
            return main;
        }
        RenderTarget target = scaled(main, WormholesClient.instance().config().viewResolution());
        ScaledViewTarget.show(target);
        return target;
    }

    void endView(int outer) {
        if (outer == 0) {
            ScaledViewTarget.show(null);
        }
    }

    /** Copies a view through the mark of its opening. A level that drew views of its own has its image here, not in {@code target}. */
    void composite(RenderTarget target, int inner, int outer) {
        RenderTarget source = captured[inner] == null ? target : images[inner];
        try {
            ApertureStencil.inside(bases[outer] + 1);
            ViewPasses.copyColor(source, images[outer], !sameSize(source, images[outer]), marks[outer]);
        } finally {
            ApertureStencil.leave(0);
        }
        captured[inner] = null;
    }

    void coat(int outer, Aperture aperture, ApertureCoating coating, boolean mirror, Matrix4fc projection, Vector4fc clipPlane) {
        if (coating.isNone(mirror)) {
            return;
        }
        try (ViewPasses.Lens lens = ViewPasses.lens(projection, clipPlane)) {
            ApertureStencil.inside(bases[outer] + 1);
            ViewPasses.coating(images[outer], aperture, coating, mirror, marks[outer]);
        } finally {
            ApertureStencil.leave(0);
        }
    }

    void finish(RenderTarget main) {
        copyColor(images[0], main, captured[0]);
        copyDepth(images[0], main, captured[0]);
        captured[0] = null;
    }

    @Override
    public void close() {
        for (int depth = 0; depth < images.length; depth++) {
            if (images[depth] != null) {
                images[depth].destroyBuffers();
                images[depth] = null;
            }
            captured[depth] = null;
            marks[depth] = null;
        }
        if (scaled != null) {
            scaled.destroyBuffers();
            scaled = null;
        }
        depthCopy.close();
    }

    /** Prepares the stencil of an image for a mark and returns the value the mark starts from. */
    int resetStencil(RenderTarget layer, RenderTarget parent, int parentBase) {
        if (parent == null || sameSize(layer, parent)) {
            RenderSystem.getDevice().createCommandEncoder().clearStencilTexture(layer.getDepthTexture(), (byte) 0);
            return 0;
        }
        // The parent will sample this image between pixels and could reach past the edge of its own mark.
        depthCopy.copyStencil(parent.getDepthTexture(), layer.getDepthTexture(), layer.width, layer.height);
        return parentBase + 1;
    }

    private static boolean sameSize(RenderTarget first, RenderTarget second) {
        return first.width == second.width && first.height == second.height;
    }

    private static void copyColor(RenderTarget source, RenderTarget target, LayerRegion region) {
        CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
        encoder.copyTextureToTexture(source.getColorTexture(), target.getColorTexture(), 0, region.left(), region.bottom(), region.left(),
            region.bottom(), region.width(), region.height());
    }

    private void copyDepth(RenderTarget source, RenderTarget target, LayerRegion region) {
        depthCopy.copy(source.getDepthTexture(), target.getDepthTexture(), region.left(), region.bottom(), region.width(), region.height());
    }

    // Openings of one level are put together one after the other, so they can share the target.
    private RenderTarget scaled(RenderTarget main, ViewResolution resolution) {
        int width = resolution.size(main.width, 0, true);
        int height = resolution.size(main.height, 0, true);
        if (width == main.width && height == main.height) {
            return main;
        }
        if (scaled == null || scaled.width != width || scaled.height != height || !sameFormats(scaled, main)) {
            if (scaled != null) {
                scaled.destroyBuffers();
            }
            scaled = IrisViewTarget.create(main, width, height);
        }
        return scaled;
    }

    private static boolean sameFormats(RenderTarget first, RenderTarget second) {
        return first.getColorTexture().getFormat() == second.getColorTexture().getFormat()
            && first.getDepthTexture().getFormat() == second.getDepthTexture().getFormat();
    }

    private TextureTarget image(RenderTarget main, int depth) {
        TextureTarget image = images[depth];
        if (image != null && sameSize(image, main) && sameFormats(image, main)) {
            return image;
        }
        if (image != null) {
            image.destroyBuffers();
        }
        images[depth] = ViewPasses.layerTarget(depth, main);
        return images[depth];
    }
}
