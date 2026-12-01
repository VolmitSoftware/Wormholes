package art.arcane.optics.gravity;

import art.arcane.optics.crossing.GravityFrame;
import art.arcane.optics.crossing.GravityRotations;

import java.util.Objects;

/**
 * One change to an entity's ledger. {@code source} is the turning or clearing source, or the reason for
 * {@link Kind#CLEAR_ALL} and {@link Kind#RESTORE}.
 */
public record GravityChange(String source, Kind kind, GravityFrame from, GravityFrame to, int flags) {
    public GravityChange {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
    }

    static GravityChange of(Object[] wire) {
        return new GravityChange((String) wire[1], Kind.values()[(Integer) wire[2]], GravityRotations.frame((Integer) wire[3]),
            GravityRotations.frame((Integer) wire[4]), (Integer) wire[5]);
    }

    Object[] wire(Object entity) {
        return new Object[]{entity, source, kind.ordinal(), GravityRotations.index(from), GravityRotations.index(to), flags};
    }

    public enum Kind {
        TURN_WORLD,
        TURN_LOCAL,
        CLEAR,
        CLEAR_ALL,
        RESTORE
    }
}
