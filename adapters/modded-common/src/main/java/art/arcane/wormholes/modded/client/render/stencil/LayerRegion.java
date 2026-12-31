package art.arcane.wormholes.modded.client.render.stencil;

/** Half-open framebuffer coordinates. Each mark is confined to the image saved for its parent. */
record LayerRegion(int left, int bottom, int right, int top) {
    int width() { return right - left; }
    int height() { return top - bottom; }

    /** The pixels a window touches, with one more on each side. */
    static LayerRegion around(PortalViewSelection.Window window, int width, int height) {
        return new LayerRegion(Math.max(0, (int) Math.floor((window.minX() + 1) * width * .5) - 1),
            Math.max(0, (int) Math.floor((window.minY() + 1) * height * .5) - 1),
            Math.min(width, (int) Math.ceil((window.maxX() + 1) * width * .5) + 1),
            Math.min(height, (int) Math.ceil((window.maxY() + 1) * height * .5) + 1));
    }

    LayerRegion mark(PortalViewSelection.Window window, int width, int height) {
        if (window == null || !(window.minX() < window.maxX() && window.minY() < window.maxY()
            && window.minX() >= -1 && window.maxX() <= 1 && window.minY() >= -1 && window.maxY() <= 1)) {
            return this;
        }
        // Match the culling projection's jitter allowance, plus two pixels for rounding at the aperture edge.
        int x0 = Math.max(left, (int) Math.floor((window.minX() + 1 - .01) * width * .5) - 2);
        int y0 = Math.max(bottom, (int) Math.floor((window.minY() + 1 - .01) * height * .5) - 2);
        int x1 = Math.min(right, (int) Math.ceil((window.maxX() + 1 + .01) * width * .5) + 2);
        int y1 = Math.min(top, (int) Math.ceil((window.maxY() + 1 + .01) * height * .5) + 2);
        return x0 < x1 && y0 < y1 ? new LayerRegion(x0, y0, x1, y1) : this;
    }

    /** The child may use a scaled Iris target. Include both taps of the linear sampler on each axis. */
    LayerRegion sampled(int outerWidth, int outerHeight, int width, int height) {
        if (outerWidth == width && outerHeight == height) return this;
        return new LayerRegion(Math.max(0, (int) ((long) left * width / outerWidth) - 1),
            Math.max(0, (int) ((long) bottom * height / outerHeight) - 1),
            Math.min(width, (int) (((long) right * width + outerWidth - 1) / outerWidth) + 1),
            Math.min(height, (int) (((long) top * height + outerHeight - 1) / outerHeight) + 1));
    }
}
