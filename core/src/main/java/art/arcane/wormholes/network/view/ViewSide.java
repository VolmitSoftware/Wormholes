package art.arcane.wormholes.network.view;

/** Which half-space of an exit portal a view stream covers, measured along the exit frame's normal. */
public enum ViewSide {
    FRONT,
    BACK,
    BOTH;

    /**
     * The exit half-space an observer sees from one side of the entry portal. The projection maps the
     * entry frame onto the exit frame with both normals flipped together, so the cells behind the entry
     * plane (away from the eye) land behind the exit plane on the same signed side.
     */
    public static ViewSide seenFrom(boolean eyeFrontSide) {
        return eyeFrontSide ? BACK : FRONT;
    }

    public ViewSide union(ViewSide other) {
        return this == other ? this : BOTH;
    }

    public boolean covers(ViewSide other) {
        return this == BOTH || this == other;
    }

    public byte code() {
        return (byte) ordinal();
    }

    public static ViewSide ofCode(int code) {
        ViewSide[] sides = values();
        return code >= 0 && code < sides.length ? sides[code] : BOTH;
    }
}
