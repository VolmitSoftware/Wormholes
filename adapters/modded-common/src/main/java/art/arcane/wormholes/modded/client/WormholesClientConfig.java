package art.arcane.wormholes.modded.client;

import art.arcane.optics.stream.ViewStreamLimits;
import art.arcane.optics.client.ClientSweep;
import art.arcane.optics.render.ViewResolution;
import art.arcane.wormholes.util.project.config.ConfigDescription;
import art.arcane.wormholes.util.project.config.ConfigDoc;
import art.arcane.wormholes.util.project.config.TomlCodec;

import java.nio.file.Path;

@ConfigDoc({
    "Wormholes client settings. ClientView streams destination sections and renders them through the portal opening.",
    "Read once when the game starts."
})
public class WormholesClientConfig {
    public static final String FILE_NAME = "wormholes-client.toml";
    public static final double MAX_HYSTERESIS_BLOCKS = 4.0D;
    public static final int MAX_SECTIONS_PER_TICK = 65535;
    public static final double MAX_ATMOSPHERE_DOMINANCE_BLOCKS = 16.0D;
    public static final int MIN_RESIDENT_LEVEL_MEMORY_MB = 64;
    public static final int MAX_RESIDENT_LEVEL_MEMORY_MB = 8192;
    public static final int DEFAULT_PORTAL_SHAPE_SUBDIVISIONS = 8;
    public static final int MAX_PORTAL_SHAPE_SUBDIVISIONS = 16;
    public static final double MAX_PORTAL_EDGE_FEATHER = 2.0D;
    public static final double DEFAULT_CAMERA_ROLL_EASE_SECONDS = 0.35D;
    public static final StreamedViewPath DEFAULT_STREAMED_VIEW_PATH = StreamedViewPath.PER_PROJECTION;
    public static final double MAX_CAMERA_ROLL_EASE_SECONDS = 2.0D;

    @ConfigDescription("Portal renderer: native uses ClientView; block-packets uses the server's standard block and entity packets. Restart the game after changing it.")
    public String renderer = Renderer.NATIVE.key();
    @ConfigDescription("Memory budget in MiB for destination worlds kept loaded behind portals on servers with seamless crossing. Closed destinations beyond it are released, oldest first.")
    public int residentLevelMemoryMb = 512;
    @ConfigDescription("Batch block writes for plate-based ClientView. The dedicated portal renderer does not write projected blocks into local chunks.")
    public boolean bulkWrite = false;
    @ConfigDescription("Edge hysteresis in blocks for plate-based ClientView. The dedicated renderer clips to the portal opening instead.")
    public double hysteresisBlocks = ClientSweep.DEFAULT_HYSTERESIS_BLOCKS;
    @ConfigDescription("Maximum chunk sections changed per tick for plate-based ClientView. 0 applies all changes; dedicated rendering streams sections progressively.")
    public int sectionsPerTick = 0;
    @ConfigDescription("Show detailed ClientView metrics on the F3 debug screen alongside the connection status.")
    public boolean showDebugOverlay = false;
    @ConfigDescription("Distance in blocks from a portal plane within which that portal's destination time and weather take over the sky. 0 keeps the local sky.")
    public double atmosphereDominanceBlocks = 2.5D;
    @ConfigDescription("Enable client mirror views when the server allows them.")
    public boolean clientMirror = true;
    @ConfigDescription("Show nested mirrors and portals through their own destinations when the server streams them.")
    public boolean clientRecursion = true;
    @ConfigDescription("Show your own reflection in mirrors drawn by this client.")
    public boolean selfReflection = true;
    @ConfigDescription("How portals open on this client. Choose tear, singularity, iris, rotate, particles or off.")
    public String portalOpenAnimation = OpenAnimation.TEAR.key();
    @ConfigDescription("Dissolve a closing portal into particles in its source world.")
    public boolean portalDissolveOnClose = true;
    @ConfigDescription("Mesh subdivisions per block along the edge of shaped portals, 1 to 16. Higher values give a smoother edge. Very large shaped portals use fewer.")
    public int portalShapeSubdivisions = DEFAULT_PORTAL_SHAPE_SUBDIVISIONS;
    @ConfigDescription("Width in blocks of a band inside the edge of shaped portals tinted with the destination's fog color, 0 to 2. 0 disables the band.")
    public double portalEdgeFeather = 0.0D;
    @ConfigDescription("Seconds over which the camera tilt left over from crossing a twisted or upside-down portal pair eases back to level, 0 to 2. 0 levels the camera at once.")
    public double cameraRollEaseSeconds = DEFAULT_CAMERA_ROLL_EASE_SECONDS;
    @ConfigDescription("Shader pack view resolution, 0.5 to 1. Lower values trade detail for speed. Native OpenGL views on 26.4.1 return to full resolution as the opening fills the screen.")
    public double shadedViewScale = ViewResolution.DEFAULT_SHADED_SCALE;
    @ConfigDescription("Resolution of a portal or mirror seen through another, as a fraction of the view it is seen through, 0.25 to 1. Each level of nesting scales again, so deeper views cost less.")
    public double nestedViewScale = ViewResolution.DEFAULT_NESTED_SCALE;
    @ConfigDescription("Streamed view path on Minecraft 26.4.1: merged draws every projection's terrain in place with one draw per layer; projection-table reads every projection from one shared table; per-projection gives each projection its own uniform blocks. Shader packs use per-projection.")
    public String streamedViewPath = DEFAULT_STREAMED_VIEW_PATH.key();

    public static WormholesClientConfig load(Path configDirectory) {
        WormholesClientConfig loaded = TomlCodec.loadOrCreate(configDirectory.resolve(FILE_NAME).toFile(), WormholesClientConfig.class);
        loaded.normalize();
        return loaded;
    }

    public void save(Path configDirectory) {
        TomlCodec.writeCanonical(configDirectory.resolve(FILE_NAME).toFile(), this);
    }

    public void normalize() {
        renderer = rendererMode().key();
        portalOpenAnimation = openAnimation().key();
        streamedViewPath = streamedViewPathMode().key();
        residentLevelMemoryMb = Math.max(MIN_RESIDENT_LEVEL_MEMORY_MB, Math.min(MAX_RESIDENT_LEVEL_MEMORY_MB, residentLevelMemoryMb));
        if (!Double.isFinite(hysteresisBlocks) || hysteresisBlocks < 0.0D) {
            hysteresisBlocks = ClientSweep.DEFAULT_HYSTERESIS_BLOCKS;
        }
        hysteresisBlocks = Math.min(MAX_HYSTERESIS_BLOCKS, hysteresisBlocks);
        sectionsPerTick = Math.max(0, Math.min(MAX_SECTIONS_PER_TICK, sectionsPerTick));
        if (!Double.isFinite(atmosphereDominanceBlocks) || atmosphereDominanceBlocks < 0.0D) {
            atmosphereDominanceBlocks = 0.0D;
        }
        atmosphereDominanceBlocks = Math.min(MAX_ATMOSPHERE_DOMINANCE_BLOCKS, atmosphereDominanceBlocks);
        portalShapeSubdivisions = Math.max(1, Math.min(MAX_PORTAL_SHAPE_SUBDIVISIONS, portalShapeSubdivisions));
        if (!Double.isFinite(portalEdgeFeather) || portalEdgeFeather < 0.0D) {
            portalEdgeFeather = 0.0D;
        }
        portalEdgeFeather = Math.min(MAX_PORTAL_EDGE_FEATHER, portalEdgeFeather);
        if (!Double.isFinite(cameraRollEaseSeconds) || cameraRollEaseSeconds < 0.0D) {
            cameraRollEaseSeconds = 0.0D;
        }
        cameraRollEaseSeconds = Math.min(MAX_CAMERA_ROLL_EASE_SECONDS, cameraRollEaseSeconds);
        ViewResolution resolution = viewResolution();
        shadedViewScale = resolution.shadedScale();
        nestedViewScale = resolution.nestedScale();
    }

    public ViewResolution viewResolution() {
        return new ViewResolution(shadedViewScale, nestedViewScale);
    }

    public Renderer rendererMode() {
        return Renderer.parse(renderer);
    }

    public StreamedViewPath streamedViewPathMode() {
        return StreamedViewPath.parse(streamedViewPath);
    }

    public long residentLevelMemoryBytes() {
        return (long) residentLevelMemoryMb * 1024L * 1024L;
    }

    public int maxFrameBytes() {
        return ViewStreamLimits.DEFAULT_MAX_FRAME_BYTES;
    }

    public OpenAnimation openAnimation() {
        return OpenAnimation.parse(portalOpenAnimation);
    }

    public enum OpenAnimation {
        TEAR, SINGULARITY, IRIS, ROTATE, PARTICLES, OFF;

        public String key() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }

        public static OpenAnimation parse(String key) {
            for (OpenAnimation mode : values()) {
                if (mode.key().equals(key)) {
                    return mode;
                }
            }
            throw new IllegalArgumentException("portal-open-animation must be tear, singularity, iris, rotate, particles or off");
        }
    }

    public enum Renderer {
        NATIVE("native"),
        BLOCK_PACKETS("block-packets");

        private final String key;

        Renderer(String key) {
            this.key = key;
        }

        public String key() {
            return key;
        }

        public static Renderer parse(String key) {
            return switch (key) {
                case "native" -> NATIVE;
                case "block-packets" -> BLOCK_PACKETS;
                case null, default -> throw new IllegalArgumentException("renderer must be native or block-packets");
            };
        }
    }

    public enum StreamedViewPath {
        PER_PROJECTION("per-projection"),
        PROJECTION_TABLE("projection-table"),
        MERGED("merged");

        private final String key;

        StreamedViewPath(String key) {
            this.key = key;
        }

        public String key() {
            return key;
        }

        public static StreamedViewPath parse(String key) {
            return switch (key) {
                case "per-projection" -> PER_PROJECTION;
                case "projection-table" -> PROJECTION_TABLE;
                case "merged" -> MERGED;
                case null, default -> throw new IllegalArgumentException("streamed-view-path must be per-projection, projection-table or merged");
            };
        }
    }

}
