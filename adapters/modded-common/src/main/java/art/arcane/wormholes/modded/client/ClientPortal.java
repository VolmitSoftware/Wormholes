package art.arcane.wormholes.modded.client;

import art.arcane.optics.client.ClientCellRules;
import art.arcane.optics.portal.PortalPose;
import art.arcane.optics.stream.ViewStreamMessage;
import art.arcane.optics.transform.Affine;
import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.optics.aperture.ApertureCoating;
import art.arcane.optics.render.ViewStyle;
import art.arcane.optics.client.ClientSweep;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongArrayList;

import java.util.Objects;

public final class ClientPortal {
    private static int styleRevision;
    private final int portalKey;
    private final LongArrayList pendingEnters;
    private final IntOpenHashSet touchedBricks;
    private PortalOpening opening;
    private Affine templateToSource;
    private ViewStreamMessage.PortalAffine placement;
    private ApertureDescriptor geometry;
    private int geometryRevision;
    private ApertureCoating coating = ApertureCoating.NONE;
    private ViewStyle style = ViewStyle.NONE;
    private ClientPlate plate;
    private ClientPortalContent content;
    private ClientSweep sweep;
    private ClientCellRules.Policy policy;
    private boolean contentDirty;
    private double hysteresis;

    public ClientPortal(int portalKey, ApertureDescriptor geometry, int geometryRevision, double hysteresis) {
        this.portalKey = portalKey;
        this.geometry = Objects.requireNonNull(geometry, "geometry");
        this.geometryRevision = geometryRevision;
        this.hysteresis = hysteresis;
        this.pendingEnters = new LongArrayList();
        this.touchedBricks = new IntOpenHashSet();
    }

    // Mesh plans and ambient emitters use coordinates from the original block aperture.
    Affine templateToSource(ViewStreamMessage.PortalAffine sample) {
        if (placement != sample) {
            placement = sample;
            templateToSource = sample == null ? null
                : sample.apertureToSource().compose(PortalPose.of(geometry).affine().inverse());
        }
        return templateToSource;
    }

    void open(WormholesClientConfig.OpenAnimation mode) {
        if (!nested() && mode != WormholesClientConfig.OpenAnimation.OFF
            && (mode == WormholesClientConfig.OpenAnimation.PARTICLES
                || (long) geometry.apertureWidth() * geometry.apertureHeight() <= PortalOpening.MAX_GRID_CELLS)) {
            opening = new PortalOpening(mode, System.nanoTime());
        }
    }

    void alreadyOpen() {
        opening = null;
    }

    public PortalOpening.Frame openingFrame() {
        if (opening == null || opening.mode() == WormholesClientConfig.OpenAnimation.PARTICLES) {
            return PortalOpening.Frame.OPEN;
        }
        PortalOpening.Frame frame = opening.frame(System.nanoTime());
        if (!frame.active()) {
            opening = null;
        }
        return frame;
    }

    boolean takeOpeningParticles(long nowNanos) {
        if (opening == null || opening.mode() != WormholesClientConfig.OpenAnimation.PARTICLES) {
            return false;
        }
        boolean fresh = nowNanos - opening.startedNanos() < PortalOpening.DURATION_NANOS;
        opening = null;
        return fresh;
    }

    public int portalKey() {
        return portalKey;
    }

    public ApertureDescriptor geometry() {
        return geometry;
    }

    public int geometryRevision() {
        return geometryRevision;
    }

    public ApertureCoating coating() {
        return coating;
    }

    public void coating(ApertureCoating next) {
        coating = Objects.requireNonNull(next, "next");
    }

    public ViewStyle style() {
        return style;
    }

    public void style(ViewStyle next) {
        Objects.requireNonNull(next, "next");
        if (!next.equals(style)) {
            styleRevision++;
        }
        style = next;
    }

    /** Advances whenever any portal's style changes, so a renderer can follow styles without visiting every portal each frame. */
    public static int styleRevision() {
        return styleRevision;
    }

    public ClientPlate plate() {
        return plate;
    }

    public ClientPortalContent content() {
        return content;
    }

    public boolean nested() {
        return geometry.parentPortalKey() != 0;
    }

    public ClientSweep sweep() {
        return sweep;
    }

    public ClientCellRules.Policy policy() {
        return policy;
    }

    public boolean ready() {
        return content != null && sweep != null;
    }

    public boolean contentDirty() {
        return contentDirty;
    }

    public void contentClean() {
        contentDirty = false;
        touchedBricks.clear();
    }

    public void markDirty() {
        contentDirty = true;
    }

    public LongArrayList pendingEnters() {
        return pendingEnters;
    }

    public IntOpenHashSet touchedBricks() {
        return touchedBricks;
    }

    public void geometry(ApertureDescriptor next, int revision) {
        if (geometry != next) {
            placement = null;
            templateToSource = null;
        }
        Objects.requireNonNull(next, "next");
        boolean changed = !geometry.equals(next);
        geometry = next;
        geometryRevision = revision;
        if (!changed) {
            return;
        }
        if (content != null) {
            policy = ClientCellRules.Policy.of(geometry, content.backingState());
            if (sweep != null) {
                sweep.reconfigure(geometry, content.cells());
            }
            contentDirty = true;
        }
    }

    public void plate(ClientPlate next) {
        Objects.requireNonNull(next, "next");
        plate = next;
        content(next);
    }

    public void patch(ClientPlate next, IntArrayList bricks) {
        Objects.requireNonNull(next, "next");
        Objects.requireNonNull(bricks, "bricks");
        if (content != plate || sweep == null) {
            plate(next);
            return;
        }
        plate = next;
        content = next;
        touchedBricks.addAll(bricks);
    }

    public void content(ClientPortalContent next) {
        Objects.requireNonNull(next, "next");
        content = next;
        policy = ClientCellRules.Policy.of(geometry, next.backingState());
        if (sweep == null) {
            sweep = new ClientSweep(geometry, next.cells(), hysteresis);
        } else if (!sweep.bounds().equals(next.cells())) {
            sweep.reconfigure(geometry, next.cells());
        }
        contentDirty = true;
    }

    public void clearContent() {
        plate = null;
        content = null;
        sweep = null;
        policy = null;
        contentDirty = false;
        pendingEnters.clear();
        touchedBricks.clear();
    }

    public void hysteresis(double value) {
        hysteresis = value;
    }

    public double eyeDistance() {
        return sweep == null ? Double.MAX_VALUE : Math.abs(sweep.eyeDot());
    }
}
