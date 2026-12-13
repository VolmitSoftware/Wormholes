package art.arcane.wormholes.clientgametest;

import art.arcane.optics.render.counters.FramePhase;
import art.arcane.optics.render.counters.FrameSnapshot;
import art.arcane.optics.render.counters.FrameWindow;
import art.arcane.optics.render.counters.GpuTiming;
import art.arcane.wormholes.modded.client.render.ClientPortalRenderer;
import art.arcane.wormholes.modded.client.render.PortalShaderScope;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.device.DeviceInfo;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Turns on the streamed projection frame counters without the debug screen and keeps the finished frames in a window
 * the caller sizes. With phases off only the renderer's entry points are timed, which isolates what the phase brackets
 * cost. Render thread only.
 */
public final class StreamedBenchTap {
    static final int MOVE_FRAMES = 120;
    static final double MOVE_BLOCKS = 1.0D;
    static final double MOVE_YAW = 8.0D;
    private static boolean enabled;
    private static boolean phases = true;
    private static FrameWindow window;
    private static int remaining;
    private static boolean frozen;
    private static boolean moving;
    private static int movedFrames;
    private static double anchorX;
    private static double anchorY;
    private static double anchorZ;
    private static float anchorYaw;
    private static float anchorPitch;

    private StreamedBenchTap() {
    }

    static boolean supported() {
        return true;
    }

    /** Adds the next {@code frames} finished frames to {@code into}, then stops adding. */
    static void start(FrameWindow into, int frames, boolean timePhases) {
        window = into;
        remaining = frames;
        phases = timePhases;
        enabled = true;
    }

    /** Whether the frames asked for by the last {@link #start} have all been added. */
    static boolean recorded() {
        return remaining == 0;
    }

    static void stop() {
        enabled = false;
        phases = true;
    }

    static Map<String, String> device() {
        DeviceInfo info = RenderSystem.getDevice().getDeviceInfo();
        Map<String, String> device = new LinkedHashMap<>();
        device.put("backend", info.backendName());
        device.put("renderer", info.name());
        device.put("vendor", info.vendorName());
        device.put("driver", info.driverInfo());
        device.put("timestampPeriod", Float.toString(info.timestampPeriod()));
        device.put("maxTexelBufferElements", Integer.toString(info.limits().maxTexelBufferElements()));
        device.put("limits", info.limits().toString());
        device.put("features", info.features().toString());
        device.put("hints", info.hintsAndWorkarounds().toString());
        return device;
    }

    /** The streamed view path the last prepared frame drew with. */
    static String path() {
        return ClientPortalRenderer.instance().streamedViewPath().key();
    }

    /** Whether a shader pack or Metal shading draws every streamed view per projection, whatever path the config asks for. */
    static boolean singlePath() {
        return PortalShaderScope.shaders() || ClientPortalRenderer.instance().streamedShadingActive();
    }

    /** Holds texture animation still, so frames drawn at different times compare exactly. */
    static void freeze(boolean freeze) {
        frozen = freeze;
    }

    /**
     * Starts or stops moving the camera every finished frame: a turn of up to {@link #MOVE_YAW} degrees either way and a
     * sideways sway of up to {@link #MOVE_BLOCKS} blocks around where the player stands now, one cycle every
     * {@link #MOVE_FRAMES} frames. Stopping puts the player back.
     */
    static void move(boolean on) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) {
            return;
        }
        if (on && !moving) {
            anchorX = player.getX();
            anchorY = player.getY();
            anchorZ = player.getZ();
            anchorYaw = player.getYRot();
            anchorPitch = player.getXRot();
            movedFrames = 0;
        } else if (!on && moving) {
            player.snapTo(anchorX, anchorY, anchorZ, anchorYaw, anchorPitch);
        }
        moving = on;
    }

    /** Places the player at step {@code step} of the cycle {@link #move} drives, relative to {@code x, y, z, yaw}. */
    static void pose(double x, double y, double z, float yaw, float pitch, int step) {
        LocalPlayer player = Minecraft.getInstance().player;
        double phase = 2.0D * Math.PI * step / MOVE_FRAMES;
        float turned = yaw + (float) (MOVE_YAW * Math.sin(2.0D * phase));
        player.snapTo(x + MOVE_BLOCKS * Math.sin(phase), y, z, turned, pitch);
        player.setOldPosAndRot();
        player.setYHeadRot(turned);
        player.yHeadRotO = turned;
    }

    public static boolean frozen() {
        return frozen;
    }

    public static boolean forced() {
        return enabled || CrossingHitchTap.portalCounting();
    }

    public static boolean skipped(FramePhase phase) {
        return enabled && !phases && phase != FramePhase.OTHER;
    }

    public static void finished(FrameSnapshot frame) {
        CrossingHitchTap.portalFrame(frame.cpuTotalNanos(), frame.cpuNanos(FramePhase.BUILDS), frame.cpuNanos(FramePhase.RESIDENCY),
            frame.gpuTiming() == GpuTiming.MEASURED ? frame.gpuTotalNanos() : -1L);
        if (enabled && window != null && remaining > 0) {
            window.add(frame);
            remaining--;
        }
        if (moving && Minecraft.getInstance().player != null) {
            movedFrames++;
            pose(anchorX, anchorY, anchorZ, anchorYaw, anchorPitch, movedFrames);
        }
    }
}
