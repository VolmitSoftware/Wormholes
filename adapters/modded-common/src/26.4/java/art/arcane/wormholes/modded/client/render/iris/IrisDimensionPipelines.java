package art.arcane.wormholes.modded.client.render.iris;

import art.arcane.wormholes.modded.client.render.PortalFramebufferScope;
import art.arcane.wormholes.modded.client.render.PortalTextureScope;
import art.arcane.wormholes.modded.mixin.client.IrisPortalPipelineAccess;
import art.arcane.wormholes.modded.mixin.client.IrisPortalRenderingAccess;
import art.arcane.wormholes.modded.mixin.client.IrisPortalShadowRendererAccess;
import com.mojang.blaze3d.systems.RenderSystem;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.pipeline.WorldRenderingPipeline;
import net.irisshaders.iris.shaderpack.ShaderPack;
import net.irisshaders.iris.shaderpack.materialmap.NamespacedId;
import net.irisshaders.iris.shadows.ShadowRenderer;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * One shader pack pipeline per destination dimension of the pack-shaded portal views, apart from the game's own: its targets
 * hold that dimension's views and their history, and its shadow pass draws only the casters a view hands it, never the
 * camera's level. A pipeline lives while a portal to its dimension is in range. Render thread only.
 */
public final class IrisDimensionPipelines {
    private static final Map<String, Entry> PIPELINES = new LinkedHashMap<>();
    private static long creations;
    private static long creationNanos;
    private static long destructions;

    private IrisDimensionPipelines() {
    }

    /** Creates the destination dimension's pipeline if it has none; false when no pack pipeline is selected. */
    public static boolean prepare(IrisMeshCamera camera) {
        RenderSystem.assertOnRenderThread();
        ShaderPack pack = Iris.getCurrentPack().orElse(null);
        if (pack == null || !(Iris.getPipelineManager().getPipelineNullable() instanceof IrisRenderingPipeline)) {
            return false;
        }
        if (PIPELINES.containsKey(camera.destination())) {
            return true;
        }
        PIPELINES.put(camera.destination(), create(pack, IrisPipelines.resolve(camera, pack)));
        return true;
    }

    static IrisViewPipelines.Scope open(IrisMeshCamera camera) {
        Entry entry = PIPELINES.get(camera.destination());
        if (entry == null) {
            throw new IllegalStateException("No pack pipeline was prepared for " + camera.destination());
        }
        return IrisViewPipelines.openPipeline(entry.rendering(), entry.settings());
    }

    /** Destroys the pipelines of dimensions no portal in range leads to. */
    public static void retain(Set<String> dimensions) {
        RenderSystem.assertOnRenderThread();
        List<String> released = new ArrayList<>();
        for (String dimension : PIPELINES.keySet()) {
            if (!dimensions.contains(dimension)) {
                released.add(dimension);
            }
        }
        if (released.isEmpty()) {
            return;
        }
        try (PortalTextureScope textures = PortalTextureScope.capture();
             PortalFramebufferScope framebuffer = PortalFramebufferScope.capture()) {
            for (String dimension : released) {
                PIPELINES.remove(dimension).rendering().destroy();
                destructions++;
            }
        }
    }

    public static void clear() {
        retain(Set.of());
    }

    public static Diagnostics diagnostics() {
        return new Diagnostics(PIPELINES.size(), creations, creationNanos, destructions);
    }

    private static Entry create(ShaderPack pack, NamespacedId programs) {
        IrisCapturedState captured = IrisCapturedState.capture();
        IrisWorldSettings previous = IrisWorldSettings.capture();
        WorldRenderingPipeline selected = Iris.getPipelineManager().getPipelineNullable();
        long started = System.nanoTime();
        try (PortalTextureScope textures = PortalTextureScope.capture();
             PortalFramebufferScope framebuffer = PortalFramebufferScope.capture()) {
            IrisRenderingPipeline rendering = IrisApertureClip.constructing(() -> new IrisRenderingPipeline(pack.getProgramSet(programs)));
            ((IrisPortalRenderingAccess) rendering).wormholes$initializedBlockIds(previous.blocks() != null);
            ShadowRenderer shadows = ((IrisPortalRenderingAccess) rendering).wormholes$shadowRenderer();
            if (shadows != null) {
                IrisPortalShadowRendererAccess access = (IrisPortalShadowRendererAccess) shadows;
                access.wormholes$renderTerrain(false);
                access.wormholes$renderTranslucent(false);
                access.wormholes$renderEntities(false);
                access.wormholes$renderPlayer(false);
                access.wormholes$renderBlockEntities(false);
                access.wormholes$renderLightBlockEntities(false);
                access.wormholes$renderDistantHorizons(false);
            }
            creations++;
            return new Entry(rendering, IrisWorldSettings.capture());
        } finally {
            creationNanos += System.nanoTime() - started;
            captured.restore();
            previous.apply();
            ((IrisPortalPipelineAccess) Iris.getPipelineManager()).wormholes$pipeline(selected);
        }
    }

    public record Diagnostics(int pipelines, long creations, long creationNanos, long destructions) {
    }

    private record Entry(IrisRenderingPipeline rendering, IrisWorldSettings settings) {
    }
}
