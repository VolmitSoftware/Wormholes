package art.arcane.wormholes.modded.client.render.iris;

final class IrisConstructionBudget {
    private int frame;
    private boolean spent;

    boolean available(int frame) {
        return !spent || this.frame != frame;
    }

    void spend(int frame) {
        this.frame = frame;
        spent = true;
    }

    void clear() {
        spent = false;
    }
}
