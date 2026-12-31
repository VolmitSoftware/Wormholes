package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.optics.aperture.ApertureCoating;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import org.joml.Matrix4fc;
import org.joml.Vector4fc;

/**
 * Puts views together that a shader pack drew over the whole main target. The image of every level is saved, one per depth,
 * and receives the views seen from it through its own stencil.
 */
final class LayerCompositor implements AutoCloseable {
    private final TextureTarget[] images;
    private final LayerRegion[] captured;
    private final LayerRegion[] marks;

    LayerCompositor(int maxDepth) {
        images = new TextureTarget[maxDepth + 1];
        captured = new LayerRegion[maxDepth + 1];
        marks = new LayerRegion[maxDepth + 1];
    }

    /** Saves the level the main target shows. A level inside an opening is only seen through the mark of that opening. */
    void capture(RenderTarget main, int depth) {
        LayerRegion region = depth == 0 ? new LayerRegion(0, 0, main.width, main.height) : marks[depth - 1];
        ViewPasses.copyImage(main, image(main, depth), region);
        captured[depth] = region;
    }

    void forget(int depth) {
        captured[depth] = null;
    }

    /** Marks the visible part of an opening in the image of its level and writes the depth of the opening there. */
    void mark(int depth, Aperture aperture, Matrix4fc projection, Vector4fc clipPlane, PortalViewSelection.Window window) {
        TextureTarget image = images[depth];
        marks[depth] = captured[depth].mark(window, image.width, image.height);
        ViewPasses.clearStencil(image);
        try (ViewPasses.Lens lens = ViewPasses.lens(projection, clipPlane)) {
            ApertureStencil.open(0);
            ViewPasses.mask(image, aperture, true, marks[depth]);
        } finally {
            ApertureStencil.leave(0);
        }
    }

    /** The target the next view of the level {@code outer} is drawn into. */
    RenderTarget beginView(int outer, RenderTarget main, PortalView view, PortalViewSelection.Window window) {
        return main;
    }

    void endView(int outer) {
    }

    /** Copies a view through the mark of its opening. A level that drew views of its own has its image here, not in {@code target}. */
    void composite(RenderTarget target, int inner, int outer) {
        RenderTarget source = captured[inner] == null ? target : images[inner];
        try {
            ApertureStencil.inside(1);
            ViewPasses.copyColor(source, images[outer], false, marks[outer]);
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
            ApertureStencil.inside(1);
            ViewPasses.coating(images[outer], aperture, coating, mirror, marks[outer]);
        } finally {
            ApertureStencil.leave(0);
        }
    }

    void finish(RenderTarget main) {
        ViewPasses.copyImage(images[0], main, captured[0]);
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
    }

    private TextureTarget image(RenderTarget main, int depth) {
        TextureTarget image = images[depth];
        if (image != null && image.width == main.width && image.height == main.height
            && image.getColorTexture().getFormat() == main.getColorTexture().getFormat()
            && image.getDepthTexture().getFormat() == main.getDepthTexture().getFormat()) {
            return image;
        }
        if (image != null) {
            image.destroyBuffers();
        }
        images[depth] = ViewPasses.layerTarget(depth, main);
        return images[depth];
    }
}
