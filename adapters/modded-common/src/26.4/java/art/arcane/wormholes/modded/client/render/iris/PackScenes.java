package art.arcane.wormholes.modded.client.render.iris;

import art.arcane.wormholes.modded.mixin.client.IrisPortalRenderingAccess;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.gl.texture.InternalTextureFormat;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.shaderpack.ShaderPack;
import net.irisshaders.iris.shaderpack.loading.ProgramArrayId;
import net.irisshaders.iris.shaderpack.loading.ProgramId;
import net.irisshaders.iris.shaderpack.programs.ProgramSet;
import net.irisshaders.iris.shaderpack.properties.PackRenderTargetDirectives;
import net.irisshaders.iris.shaderpack.programs.ProgramSource;
import net.irisshaders.iris.targets.RenderTarget;
import net.irisshaders.iris.targets.RenderTargets;

import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds, from a loaded shader pack's own programs, the colour buffer that holds its lit opaque scene once its deferred
 * passes have run, so a view can be written into it before the pack draws its translucent geometry. A pack has such a
 * scene when its last deferred program reads a buffer its opaque terrain program writes (it lights the opaque gbuffer)
 * and writes exactly one floating point colour buffer (linear radiance). Packs that light their opaque scene only in
 * composite passes, after the translucents, have none; their views stay composited after the final pass.
 * <p>
 * A view placed in the scene stands on its aperture plane in the pack's depth. A pack's temporal pass reprojects every
 * pixel by that depth, so the view's true depth has to be in depthtex0 by then: the temporal pass is the last composite
 * program that reads depthtex0, writes the scene buffer, and reads and writes a buffer that is never cleared (its history).
 * A pack with a scene but no such pass keeps its views after the final pass, since nothing would hand its temporal pass
 * the view's depth.
 */
public final class PackScenes {
    private static final Pattern DEPTH = Pattern.compile("^\\s*uniform\\s+sampler2D\\s+depthtex0\\s*;", Pattern.MULTILINE);
    private static final Pattern SAMPLER = Pattern.compile("^\\s*uniform\\s+sampler2D\\s+(colortex(\\d+)|gcolor|gdepth|gnormal|composite|gaux([1-4]))\\s*;",
        Pattern.MULTILINE);
    /**
     * Assumed, not measured: a pack lighting in Rec.2020 primaries converts its sRGB albedo with a matrix named this way in
     * its lighting program. A pack without the name is taken to light in sRGB primaries.
     */
    private static final Pattern REC2020_WORKING = Pattern.compile("\\brec709_?to_?rec2020\\b", Pattern.CASE_INSENSITIVE);
    private static final Set<InternalTextureFormat> LINEAR = Set.of(InternalTextureFormat.R11F_G11F_B10F, InternalTextureFormat.RGB16F,
        InternalTextureFormat.RGBA16F, InternalTextureFormat.RGB32F, InternalTextureFormat.RGBA32F);
    private static final Map<IrisRenderingPipeline, Optional<Scene>> FOUND = new WeakHashMap<>();

    private PackScenes() {
    }

    /**
     * The colortex holding the lit opaque scene after the deferred passes, linear radiance in a floating point format,
     * whether that radiance is in Rec.2020 primaries rather than the sRGB primaries of a vanilla frame, and the name of the
     * composite program that reprojects the scene over time, or null when the pack has none.
     */
    public record Scene(int target, boolean rec2020, String temporal) {
    }

    /** The scene of the pack {@code pipeline} runs, or null when the pack lights its opaque scene after its translucents. */
    public static Scene of(IrisRenderingPipeline pipeline) {
        return FOUND.computeIfAbsent(pipeline, PackScenes::find).orElse(null);
    }

    private static Optional<Scene> find(IrisRenderingPipeline pipeline) {
        ShaderPack pack = Iris.getCurrentPack().orElse(null);
        if (pack == null) {
            return Optional.empty();
        }
        ProgramSet programs = pack.getProgramSet(Iris.getCurrentDimension());
        ProgramSource lighting = null;
        for (ProgramSource deferred : programs.getComposite(ProgramArrayId.Deferred)) {
            if (deferred != null && deferred.isValid()) {
                lighting = deferred;
            }
        }
        ProgramSource terrain = programs.get(ProgramId.TerrainSolid).or(() -> programs.get(ProgramId.Terrain)).orElse(null);
        if (lighting == null || terrain == null || lighting.getFragmentSource().isEmpty()) {
            return Optional.empty();
        }
        Set<Integer> gbuffer = new HashSet<>();
        for (int buffer : terrain.getDirectives().getDrawBuffers()) {
            gbuffer.add(buffer);
        }
        String source = lighting.getFragmentSource().get();
        if (!reads(source, gbuffer)) {
            return Optional.empty();
        }
        RenderTargets targets = ((IrisPortalRenderingAccess) (Object) pipeline).wormholes$renderTargets();
        int scene = -1;
        for (int buffer : lighting.getDirectives().getDrawBuffers()) {
            if (buffer < targets.getRenderTargetCount() && targets.get(buffer) != null && LINEAR.contains(targets.get(buffer).getInternalFormat())) {
                if (scene >= 0) {
                    return Optional.empty();
                }
                scene = buffer;
            }
        }
        if (scene < 0) {
            return Optional.empty();
        }
        return Optional.of(new Scene(scene, REC2020_WORKING.matcher(source).find(), temporal(programs, scene)));
    }

    private static String temporal(ProgramSet programs, int scene) {
        Int2ObjectMap<PackRenderTargetDirectives.RenderTargetSettings> settings = programs.getPackDirectives().getRenderTargetDirectives()
            .getRenderTargetSettings();
        String temporal = null;
        for (ProgramSource composite : programs.getComposite(ProgramArrayId.Composite)) {
            if (composite == null || !composite.isValid() || composite.getFragmentSource().isEmpty()) {
                continue;
            }
            String source = composite.getFragmentSource().get();
            int[] drawn = composite.getDirectives().getDrawBuffers();
            if (!DEPTH.matcher(source).find() || !contains(drawn, scene)) {
                continue;
            }
            Set<Integer> history = new HashSet<>();
            for (int buffer : drawn) {
                PackRenderTargetDirectives.RenderTargetSettings target = settings.get(buffer);
                if (target != null && !target.shouldClear()) {
                    history.add(buffer);
                }
            }
            if (reads(source, history)) {
                temporal = composite.getName();
            }
        }
        return temporal;
    }

    private static boolean contains(int[] buffers, int buffer) {
        for (int candidate : buffers) {
            if (candidate == buffer) {
                return true;
            }
        }
        return false;
    }

    private static boolean reads(String fragment, Set<Integer> buffers) {
        Matcher matcher = SAMPLER.matcher(fragment);
        while (matcher.find()) {
            if (buffers.contains(index(matcher))) {
                return true;
            }
        }
        return false;
    }

    private static int index(Matcher matcher) {
        if (matcher.group(2) != null) {
            return Integer.parseInt(matcher.group(2));
        }
        if (matcher.group(3) != null) {
            return 3 + Integer.parseInt(matcher.group(3));
        }
        return switch (matcher.group(1)) {
            case "gcolor" -> 0;
            case "gdepth" -> 1;
            case "gnormal" -> 2;
            default -> 3;
        };
    }

    /** The texture the scene is in after the deferred passes, where every later reader looks for it. */
    public static RenderTarget target(IrisRenderingPipeline pipeline, Scene scene) {
        return ((IrisPortalRenderingAccess) (Object) pipeline).wormholes$renderTargets().get(scene.target());
    }
}
