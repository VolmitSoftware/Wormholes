package art.arcane.wormholes.network.client;

import java.util.List;

import art.arcane.optics.stream.ViewStreamCapability;
import art.arcane.optics.stream.ViewStreamCodec;
import art.arcane.optics.stream.ViewStreamExtension;

public final class ClientViewExtensions {
    public static final long FX_EMITTERS = 1L << ViewStreamCapability.FIRST_EXTENSION_BIT;
    public static final long REMOTE_VIEW = FX_EMITTERS << 3;
    public static final long SEAMLESS_TRAVEL = FX_EMITTERS << 4;
    public static final long ROOT_SOURCE = FX_EMITTERS << 5;
    public static final long LOCAL_DESTINATION = FX_EMITTERS << 6;
    public static final long ARRIVAL_PREPARATION = FX_EMITTERS << 7;
    public static final long PORTAL_USE = FX_EMITTERS << 8;
    public static final long PORTAL_ACTION = FX_EMITTERS << 9;
    public static final long PORTAL_EFFECTS = FX_EMITTERS << 10;
    public static final long PORTAL_PICK = FX_EMITTERS << 11;
    public static final long PORTAL_GRAB = FX_EMITTERS << 12;
    public static final long PORTAL_GRAB_SNAP = FX_EMITTERS << 13;
    public static final long PORTAL_GRAB_CONTROLS = FX_EMITTERS << 14;
    public static final List<ViewStreamExtension<?>> ALL = List.of(FxExtension.INSTANCE, RootSourceExtension.INSTANCE, ArrivalExtension.INSTANCE);
    public static final ViewStreamCodec CODEC = new ViewStreamCodec(ALL);

    private ClientViewExtensions() {
    }
}
