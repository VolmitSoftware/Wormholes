package art.arcane.wormholes.modded.client.render.stencil;

/**
 * How deep the views of a frame are nested, whether they are seen through an odd number of mirrors, and how many the frame
 * may still draw. The stencil value of a level is its depth.
 */
public final class ViewNesting {
    public static final int MAX_REFERENCE = 255;

    private final boolean[] mirrored;
    private int depth;
    private int remainingViews;
    private boolean stencilCleared;

    public ViewNesting(int maxDepth) {
        if (maxDepth < 1 || maxDepth > MAX_REFERENCE) {
            throw new IllegalArgumentException("View depth must be between 1 and " + MAX_REFERENCE + ": " + maxDepth);
        }
        mirrored = new boolean[maxDepth + 1];
    }

    public void beginFrame(int viewBudget) {
        if (nested()) {
            throw new IllegalStateException("A frame cannot begin inside a view");
        }
        remainingViews = Math.max(0, viewBudget);
        stencilCleared = false;
    }

    /** True for the first caller of the frame, which then clears the stencil. */
    public boolean claimStencilClear() {
        boolean first = !stencilCleared;
        stencilCleared = true;
        return first;
    }

    public boolean claimView() {
        if (remainingViews == 0) {
            return false;
        }
        remainingViews--;
        return true;
    }

    public int remainingViews() {
        return remainingViews;
    }

    public int depth() {
        return depth;
    }

    public boolean nested() {
        return depth > 0;
    }

    public boolean mirrored() {
        return mirrored[depth];
    }

    public boolean canEnter(int requestedDepth) {
        return depth < Math.min(requestedDepth, mirrored.length - 1);
    }

    /** Opens a view and returns its depth. */
    public int enter(boolean reflecting) {
        if (depth == mirrored.length - 1) {
            throw new IllegalStateException("Views are already nested " + depth + " deep");
        }
        mirrored[depth + 1] = mirrored[depth] ^ reflecting;
        return ++depth;
    }

    public void exit() {
        if (!nested()) {
            throw new IllegalStateException("No view is open");
        }
        depth--;
    }
}
