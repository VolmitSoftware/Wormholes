package art.arcane.wormholes.modded.client.render.sodium;

import org.jetbrains.annotations.Nullable;

/** The portal views that are open inside each other, and the state each one puts back when it closes. */
public final class SodiumNesting<S> {
    private @Nullable Open<S> current;

    /** Depth of the innermost open view, 0 when nothing is open. */
    public int slot() {
        return current == null ? 0 : current.depth();
    }

    public @Nullable View<S> innermost() {
        return current == null ? null : current.view();
    }

    public void open(int depth, View<S> view) {
        if (depth <= slot()) {
            throw new IllegalStateException("Portal view at depth " + depth + " opened inside depth " + slot());
        }
        current = new Open<>(depth, view, view.save(), current);
    }

    public void close(View<S> view) {
        Open<S> closing = current;
        if (closing == null || closing.view() != view) {
            throw new IllegalStateException("Only the innermost portal view can close, at depth " + slot());
        }
        current = closing.outer();
        view.load(closing.saved());
    }

    public interface View<S> {
        S save();

        void load(S saved);
    }

    private record Open<S>(int depth, View<S> view, S saved, @Nullable Open<S> outer) {
    }
}
