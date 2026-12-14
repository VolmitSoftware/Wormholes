package art.arcane.wormholes.modded.client;

import art.arcane.optics.stream.ViewStreamMessage.PortalAffine;

/** Blend for one server tick. Every pass in a frame must see the same aperture. */
final class PortalSamples {
    private static final long TICK_NANOS = 50_000_000L;
    private PortalAffine previous;
    private PortalAffine latest;
    private PortalAffine rendered;
    private long received;
    private long renderedAt;

    PortalAffine latest() {
        return latest;
    }

    void accept(PortalAffine sample, long now) {
        if (latest == null || sample.sampleRevision() > latest.sampleRevision()) {
            previous = latest == null ? null : render(now);
            latest = sample;
            received = now;
            rendered = null;
        }
    }

    PortalAffine render(long frame) {
        if (previous == null || frame - received >= TICK_NANOS) {
            previous = null;
            return latest;
        }
        if (rendered == null || renderedAt != frame) {
            renderedAt = frame;
            rendered = previous.interpolate(latest, Math.max(0L, frame - received) / (double) TICK_NANOS);
        }
        return rendered;
    }
}
