package art.arcane.wormholes.clientgametest.vanillamixin;

import art.arcane.wormholes.clientgametest.VanillaPipelinePreparationTap;
import art.arcane.wormholes.modded.client.render.ClientPortalRenderer;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import art.arcane.wormholes.clientgametest.VanillaPipelinePreparationTap.BankAccess;
import art.arcane.wormholes.clientgametest.VanillaPipelinePreparationTap.Counts;
import art.arcane.wormholes.clientgametest.VanillaPipelinePreparationTap.Key;
import art.arcane.wormholes.clientgametest.VanillaPipelinePreparationTap.Product;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.blaze3d.pipeline.PipelineCache;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
import com.mojang.renderpearl.backend.opengl.GlRenderPipeline;
import com.mojang.renderpearl.frontend.FrontendRenderPipeline;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

@Mixin(targets = "art.arcane.wormholes.modded.client.render.PortalPipelines", remap = false)
public abstract class VanillaPipelinePreparationAccess implements BankAccess {
    @Accessor("descriptors")
    public abstract List<RenderPipeline> wormholesTest$descriptors();

    @Accessor("tableDescriptors")
    public abstract List<RenderPipeline> wormholesTest$tableDescriptors();

    @Accessor("terrain")
    public abstract EnumMap<ChunkSectionLayer, RenderPipeline> wormholesTest$terrain();

    @Accessor("reflectedTerrain")
    public abstract EnumMap<ChunkSectionLayer, RenderPipeline> wormholesTest$reflectedTerrain();

    @Accessor("rgssTerrain")
    public abstract EnumMap<ChunkSectionLayer, RenderPipeline> wormholesTest$rgssTerrain();

    @Accessor("reflectedRgssTerrain")
    public abstract EnumMap<ChunkSectionLayer, RenderPipeline> wormholesTest$reflectedRgssTerrain();

    @Accessor("composite")
    public abstract RenderPipeline wormholesTest$compositeDescriptor();

    @Accessor("compositeShape")
    public abstract RenderPipeline wormholesTest$compositeShapeDescriptor();

    @Accessor("feather")
    public abstract RenderPipeline wormholesTest$featherDescriptor();

    @Accessor("layer")
    public abstract RenderPipeline wormholesTest$layerDescriptor();

    @Accessor("sky")
    public abstract RenderPipeline wormholesTest$skyDescriptor();

    @Accessor("sceneDepth")
    public abstract RenderPipeline wormholesTest$sceneDepthDescriptor();

    @Accessor("packDepth")
    public abstract RenderPipeline wormholesTest$packDepthDescriptor();

    @Accessor("packRegionProbe")
    public abstract RenderPipeline wormholesTest$packRegionProbeDescriptor();

    @Accessor("prepared")
    public abstract boolean prepared();

    @Accessor("closed")
    public abstract boolean closed();

    @Invoker("terrain")
    public abstract CompiledRenderPipeline wormholesTest$getTerrain(ChunkSectionLayer layer, boolean reflected, boolean rgss, RenderPass pass);

    @Invoker("composite")
    public abstract CompiledRenderPipeline wormholesTest$getComposite(RenderPass pass);

    @Invoker("compositeShape")
    public abstract CompiledRenderPipeline wormholesTest$getCompositeShape(RenderPass pass);

    @Invoker("feather")
    public abstract CompiledRenderPipeline wormholesTest$getFeather(RenderPass pass);

    @Invoker("layer")
    public abstract CompiledRenderPipeline wormholesTest$getLayer(RenderPass pass);

    @Invoker("sky")
    public abstract CompiledRenderPipeline wormholesTest$getSky(RenderPass pass);

    @Invoker("sceneDepth")
    public abstract CompiledRenderPipeline wormholesTest$getSceneDepth(RenderPass pass);

    @Invoker("packDepth")
    public abstract CompiledRenderPipeline wormholesTest$getPackDepth(boolean probe, RenderPass pass);

    @Unique
    private Map<PipelineCache.Key, CompiledRenderPipeline> wormholesTest$compiled() {
        try {
            Field field = ((Object) this).getClass().getDeclaredField("compiled");
            field.setAccessible(true);
            return ((ProgramsAccess) field.get(this)).wormholesTest$programs();
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Fixed bank has no readable compiled program cache", failure);
        }
    }

    @Unique
    private PipelineCache.Key wormholesTest$compiledKey(RenderPipeline descriptor) {
        PipelineCache.Key found = null;
        for (PipelineCache.Key entry : wormholesTest$compiled().keySet()) {
            if (entry.pipeline() == descriptor) {
                VanillaPipelinePreparationTap.require(found == null, "fixed descriptor compiled for more than one pass layout: " + descriptor.getLocation());
                found = entry;
            }
        }
        VanillaPipelinePreparationTap.require(found != null, "fixed descriptor has no compiled program: " + descriptor.getLocation());
        return found;
    }

    @Unique
    private static RenderPass wormholesTest$pass(RenderPassLayout.Subpass subpass) {
        InvocationHandler handler = (Object proxy, Method method, Object[] arguments) -> {
            if (method.getName().equals("activeSubpass") && method.getParameterCount() == 0) {
                return subpass;
            }
            throw new UnsupportedOperationException("Fixed getter probe pass only reports its subpass: " + method.getName());
        };
        return (RenderPass) Proxy.newProxyInstance(RenderPass.class.getClassLoader(), new Class<?>[] {RenderPass.class}, handler);
    }

    @Override
    public boolean openGl() {
        for (CompiledRenderPipeline compiled : wormholesTest$compiled().values()) {
            if (compiled instanceof FrontendRenderPipeline frontend && !(frontend.backendRenderPipeline() instanceof GlRenderPipeline)) {
                return false;
            }
        }
        return true;
    }

    @Override
    public List<Key> keys() {
        return List.of(Key.values());
    }

    @Override
    public int descriptorCount() {
        return wormholesTest$descriptors().size();
    }

    @Override
    public int compiledCount() {
        return wormholesTest$compiled().size();
    }

    @Override
    public List<Object> compiledDescriptors() {
        List<Object> descriptors = new ArrayList<>(wormholesTest$compiled().size());
        for (PipelineCache.Key key : wormholesTest$compiled().keySet()) {
            descriptors.add(key.pipeline());
        }
        return descriptors;
    }

    @Override
    public Map<String, List<?>> compiledGroups() {
        return Map.of("table", wormholesTest$tableDescriptors());
    }

    @Override
    public boolean containsDescriptor(Object descriptor) {
        for (RenderPipeline entry : wormholesTest$descriptors()) {
            if (entry == descriptor) {
                return true;
            }
        }
        return false;
    }

    @Override
    public Product product(Key key) {
        RenderPipeline descriptor = wormholesTest$descriptor(key);
        CompiledRenderPipeline compiled = wormholesTest$compiled().get(wormholesTest$compiledKey(descriptor));
        VanillaPipelinePreparationTap.require(compiled instanceof FrontendRenderPipeline,
            "fixed product is not a native RenderPearl frontend pipeline: " + key);
        FrontendRenderPipeline frontend = (FrontendRenderPipeline) compiled;
        VanillaPipelinePreparationTap.require(frontend.backendRenderPipeline() instanceof GlRenderPipeline,
            "fixed-bank acceptance requires the actual OpenGL backend: " + key);
        GlRenderPipeline backend = (GlRenderPipeline) frontend.backendRenderPipeline();
        return new Product(key, descriptor, compiled, backend.program(), backend.program().getProgramId(), !compiled.isClosed());
    }

    @Override
    public void verifyGetter(Product expected) {
        Key key = expected.key();
        RenderPass pass = wormholesTest$pass(wormholesTest$compiledKey((RenderPipeline) expected.descriptor()).subpass());
        CompiledRenderPipeline result = key.terrain()
            ? wormholesTest$getTerrain(key.layer(), key.reflected(), key.rgss(), pass)
            : switch (key) {
                case COMPOSITE -> wormholesTest$getComposite(pass);
                case COMPOSITE_SHAPE -> wormholesTest$getCompositeShape(pass);
                case FEATHER -> wormholesTest$getFeather(pass);
                case LAYER -> wormholesTest$getLayer(pass);
                case SKY -> wormholesTest$getSky(pass);
                case SCENE_DEPTH -> wormholesTest$getSceneDepth(pass);
                case PACK_DEPTH -> wormholesTest$getPackDepth(false, pass);
                case PACK_REGION_PROBE -> wormholesTest$getPackDepth(true, pass);
                default -> throw new AssertionError("Unsupported fixed getter: " + key);
            };
        VanillaPipelinePreparationTap.require(result == expected.compiled(), "fixed getter replaced its compiled handle: " + key);
    }

    public RenderPipeline wormholesTest$descriptor(Key key) {
        RenderPipeline descriptor;
        if (key.terrain()) {
            EnumMap<ChunkSectionLayer, RenderPipeline> bank = key.rgss()
                ? key.reflected() ? wormholesTest$reflectedRgssTerrain() : wormholesTest$rgssTerrain()
                : key.reflected() ? wormholesTest$reflectedTerrain() : wormholesTest$terrain();
            descriptor = bank.get(key.layer());
            VanillaPipelinePreparationTap.require(descriptor != null && descriptor.getShaderDefines().flags().contains("USE_RGSS") == key.rgss()
                && (!key.reflected() || !descriptor.isCull()), "fixed terrain descriptor has incorrect RGSS or reflection state: " + key);
        } else {
            descriptor = switch (key) {
                case COMPOSITE -> wormholesTest$compositeDescriptor();
                case COMPOSITE_SHAPE -> wormholesTest$compositeShapeDescriptor();
                case FEATHER -> wormholesTest$featherDescriptor();
                case LAYER -> wormholesTest$layerDescriptor();
                case SKY -> wormholesTest$skyDescriptor();
                case SCENE_DEPTH -> wormholesTest$sceneDepthDescriptor();
                case PACK_DEPTH -> wormholesTest$packDepthDescriptor();
                case PACK_REGION_PROBE -> wormholesTest$packRegionProbeDescriptor();
                default -> throw new AssertionError("Unsupported fixed descriptor: " + key);
            };
        }
        return descriptor;
    }

    @Mixin(targets = "art.arcane.wormholes.modded.client.render.PortalPipelines$Programs", remap = false)
    public interface ProgramsAccess {
        @Accessor("programs")
        Map<PipelineCache.Key, CompiledRenderPipeline> wormholesTest$programs();
    }

    @Mixin(value = ClientPortalRenderer.class, remap = false)
    public abstract static class Renderer implements VanillaPipelinePreparationTap.RendererAccess {
        @Accessor("portals")
        public abstract Int2ObjectOpenHashMap<?> wormholesTest$portals();

        @Override
        public BankAccess bank() {
            return VanillaPipelinePreparationTap.assignedBank();
        }

        @Override
        public int portalCount() {
            return wormholesTest$portals().size();
        }
    }

    @Mixin(targets = "art.arcane.wormholes.modded.client.render.PortalPipelines", remap = false)
    public abstract static class Lifecycle {
        @Unique
        private Counts wormholesTest$before;
        @Unique
        private boolean wormholesTest$wasPrepared;
        @Unique
        private long wormholesTest$prepareStarted;

        @Inject(method = "prepare()V", at = @At("HEAD"), require = 1, allow = 1)
        private void wormholesTest$begin(CallbackInfo callback) {
            wormholesTest$before = VanillaPipelinePreparationTap.counts();
            wormholesTest$wasPrepared = ((BankAccess) (Object) this).prepared();
            wormholesTest$prepareStarted = System.nanoTime();
        }

        @Inject(method = "prepare()V", at = @At("RETURN"), require = 1)
        private void wormholesTest$prepared(CallbackInfo callback) {
            if (!wormholesTest$wasPrepared) {
                long finished = System.nanoTime();
                VanillaPipelinePreparationTap.prepared((BankAccess) (Object) this, wormholesTest$before,
                    wormholesTest$prepareStarted, finished);
            }
        }
    }

    @Mixin(value = ClientPortalRenderer.class, remap = false)
    public abstract static class ResourceCompletion {
        @WrapOperation(method = {"resourcesReady()V", "closePipelines()V"},
            at = @At(value = "FIELD", target = "Lart/arcane/wormholes/modded/client/render/ClientPortalRenderer;pipelines:Lart/arcane/wormholes/modded/client/render/PortalPipelines;",
                opcode = Opcodes.PUTFIELD), require = 2, allow = 2)
        private void wormholesTest$bankAssigned(ClientPortalRenderer renderer, @Coerce BankAccess bank, Operation<Void> original) {
            original.call(renderer, bank);
            VanillaPipelinePreparationTap.bankAssigned(bank);
        }

        @Inject(method = "resourcesReady()V", at = @At("RETURN"), require = 1, allow = 1)
        private void wormholesTest$ready(CallbackInfo callback) {
            VanillaPipelinePreparationTap.resourcesReady(((VanillaPipelinePreparationTap.RendererAccess) this).bank());
        }
    }
}
