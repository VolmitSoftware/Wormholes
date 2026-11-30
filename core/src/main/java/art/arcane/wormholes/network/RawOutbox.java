package art.arcane.wormholes.network;

import java.util.ArrayDeque;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

final class RawOutbox {
    private final int nonControlCapacity;
    private final int totalCapacity;
    private final ArrayDeque<OutboundFrame> control = new ArrayDeque<>();
    private final ArrayDeque<OutboundFrame> data = new ArrayDeque<>();

    RawOutbox(int nonControlCapacity, int controlReserve) {
        if (nonControlCapacity <= 0) {
            throw new IllegalArgumentException("nonControlCapacity must be positive");
        }
        if (controlReserve <= 0) {
            throw new IllegalArgumentException("controlReserve must be positive");
        }
        this.nonControlCapacity = nonControlCapacity;
        this.totalCapacity = nonControlCapacity + controlReserve;
    }

    synchronized boolean offer(OutboundFrame frame) {
        boolean controlFrame = isControl(frame);
        if (size() >= totalCapacity || (!controlFrame && data.size() >= nonControlCapacity)) {
            return false;
        }
        if (controlFrame) {
            control.addLast(frame);
        } else {
            data.addLast(frame);
        }
        notifyAll();
        return true;
    }

    /** Control frames always; data frames only while {@code dataAllowed} holds. Call {@link #wake()} when it may flip. */
    synchronized OutboundFrame poll(long timeout, TimeUnit unit, BooleanSupplier dataAllowed) throws InterruptedException {
        long remainingNanos = unit.toNanos(timeout);
        long deadline = System.nanoTime() + remainingNanos;
        while (control.isEmpty() && (data.isEmpty() || !dataAllowed.getAsBoolean())) {
            if (remainingNanos <= 0L) {
                return null;
            }
            TimeUnit.NANOSECONDS.timedWait(this, remainingNanos);
            remainingNanos = deadline - System.nanoTime();
        }
        return control.isEmpty() ? data.removeFirst() : control.removeFirst();
    }

    synchronized boolean hasSendable(BooleanSupplier dataAllowed) {
        return !control.isEmpty() || (!data.isEmpty() && dataAllowed.getAsBoolean());
    }

    synchronized void wake() {
        notifyAll();
    }

    synchronized void clear() {
        control.clear();
        data.clear();
    }

    static boolean isControl(OutboundFrame frame) {
        if (frame == OutboundFrame.CLOSE) {
            return true;
        }
        WireMessage message = frame.message();
        WireMessageType type = message instanceof WireMessage.Routed routed ? routed.innerType() : message.type();
        return type != WireMessageType.SIDEBAND_FRAGMENT && !TerrainTraffic.isTerrain(type);
    }

    synchronized int dataSize() {
        return data.size();
    }

    synchronized int size() {
        return control.size() + data.size();
    }
}
