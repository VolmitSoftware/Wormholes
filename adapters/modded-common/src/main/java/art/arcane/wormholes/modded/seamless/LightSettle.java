package art.arcane.wormholes.modded.seamless;

import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/**
 * Whether a column's light has caught up with its block changes. A column sent before the light engine finishes carries the
 * old light, and the server only resends light for columns on the edge of a player's view, so the client would keep it.
 */
public final class LightSettle {
    private boolean changed;
    private CompletableFuture<?> wait;

    public void changed() {
        changed = true;
    }

    /** The light wait is requested after the change's own light task, so its completion covers that change. */
    public boolean settled(Supplier<CompletableFuture<?>> pendingLight) {
        if (changed) {
            changed = false;
            wait = pendingLight.get();
        }
        if (wait == null) {
            return true;
        }
        if (!wait.isDone()) {
            return false;
        }
        wait = null;
        return true;
    }
}
