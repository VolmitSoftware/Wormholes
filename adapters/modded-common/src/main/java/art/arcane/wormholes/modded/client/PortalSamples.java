package art.arcane.wormholes.modded.client;

import art.arcane.optics.stream.ViewStreamMessage.PortalAffine;

import java.util.function.DoubleFunction;

/** Blend for one server tick. Every pass in a frame must see the same aperture. */
final class PortalSamples {
    private static final long TICK_NANOS = 50_000_000L;
    private DoubleFunction<PortalAffine> transition;
    private PortalAffine latest;
    private PortalAffine rendered;
    private long received;
    private long renderedAt;

    PortalAffine latest() {
        return latest;
    }

    void accept(PortalAffine sample, long now) {
        if (latest == null || sample.sampleRevision() > latest.sampleRevision()) {
            transition = latest == null ? null : render(now).interpolation(sample);
            latest = sample;
            received = now;
            rendered = null;
        }
    }

    PortalAffine render(long frame) {
        if (transition == null || frame - received >= TICK_NANOS) {
            transition = null;
            rendered = null;
            return latest;
        }
        if (rendered == null || renderedAt != frame) {
            renderedAt = frame;
            rendered = transition.apply(Math.max(0L, frame - received) / (double) TICK_NANOS);
        }
        return rendered;
    }
}
