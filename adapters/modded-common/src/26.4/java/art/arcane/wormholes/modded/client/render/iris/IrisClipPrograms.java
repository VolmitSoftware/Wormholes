package art.arcane.wormholes.modded.client.render.iris;

import art.arcane.wormholes.modded.client.render.dh.DhClipPrograms;
import art.arcane.wormholes.modded.client.ClientRenderAccess;
import com.mojang.logging.LogUtils;
import io.github.douira.glsl_transformer.ast.transform.TransformationException;
import io.github.douira.glsl_transformer.parser.ParsingException;
import net.irisshaders.iris.pipeline.transform.PatchShaderType;
import net.irisshaders.iris.pipeline.transform.parameter.Parameters;
import net.irisshaders.iris.pipeline.transform.transformer.CommonTransformer;
import org.lwjgl.opengl.GL20C;
import org.slf4j.Logger;

import java.util.Map;

public final class IrisClipPrograms {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String SKY_PREFIX = "sky_";
    private static int distantScopes;

    private IrisClipPrograms() {
    }

    public static Map<PatchShaderType, String> transform(String name, Parameters parameters, Map<PatchShaderType, String> sources) {
        boolean shadow = shadowClipped(name, parameters);
        if (sources == null || !shadow && !clipped(name, parameters)) {
            return null;
        }
        try {
            return switch (parameters.patch) {
                case DH_TERRAIN, DH_GENERIC -> IrisClipTransformation.transformDistant(sources);
                default -> shadow ? IrisClipTransformation.transformShadow(sources) : IrisClipTransformation.transform(sources);
            };
        } catch (IllegalArgumentException | IllegalStateException | ParsingException | TransformationException failure) {
            LOGGER.warn("Portal views draw shader program {} without the portal clip plane", name, failure);
            return null;
        }
    }

    public static Binding bind(int program) {
        for (int distance = 0; distance < IrisClipTransformation.MAX_DISTANCES; distance++) {
            int world = GL20C.glGetUniformLocation(program, IrisClipTransformation.worldUniform(distance));
            if (world >= 0) {
                return new Binding(world, distance, IrisClipUniforms.Space.WORLD);
            }
            int view = GL20C.glGetUniformLocation(program, IrisClipTransformation.viewUniform(distance));
            if (view >= 0) {
                return new Binding(view, distance, IrisClipUniforms.Space.VIEW);
            }
            int location = GL20C.glGetUniformLocation(program, IrisClipTransformation.uniform(distance));
            if (location >= 0) {
                return new Binding(location, distance, IrisClipUniforms.Space.CLIP);
            }
        }
        return Binding.NONE;
    }

    public static DistantBinding bindDistant(int program) {
        return new DistantBinding(bind(program), GL20C.glGetUniformLocation(program, IrisClipTransformation.DISTANT_DEPTH));
    }

    public static boolean owns(String uniform) {
        return uniform.startsWith(IrisClipTransformation.UNIFORM) || uniform.startsWith(IrisClipTransformation.VIEW_UNIFORM)
            || uniform.startsWith(IrisClipTransformation.WORLD_UNIFORM)
            || uniform.equals(IrisClipTransformation.DISTANT_DEPTH);
    }

    public static void apply(DistantBinding binding) {
        if (distantScopes > 0) {
            applyDistant(binding);
        } else {
            binding.clipping().upload();
        }
    }

    public static DistantScope distant() {
        distantScopes++;
        return new DistantScope();
    }

    public static void applyDistant(DistantBinding binding) {
        IrisClipUniforms.upload(binding.clipping().location(), binding.clipping().distance(), DhClipPrograms.plane());
        if (binding.depth() < 0) {
            return;
        }
        boolean zeroToOne = ClientRenderAccess.zeroToOneDepth();
        GL20C.glUniform2f(binding.depth(), zeroToOne ? -2.0F : -1.0F, zeroToOne ? 1.0F : 0.0F);
    }

    static boolean clipped(String name, Parameters parameters) {
        return switch (parameters.patch) {
            case VANILLA -> name != null && !name.startsWith(SKY_PREFIX) && !CommonTransformer.isShadowPass(parameters, name);
            case SODIUM, DH_TERRAIN, DH_GENERIC -> !CommonTransformer.isShadowPass(parameters, name);
            case COMPOSITE, COMPUTE -> false;
        };
    }

    /** Shadow programs of the world's own terrain and entities, which a layer's shadow map clips. */
    static boolean shadowClipped(String name, Parameters parameters) {
        return switch (parameters.patch) {
            case VANILLA -> name != null && !name.startsWith(SKY_PREFIX) && CommonTransformer.isShadowPass(parameters, name);
            case SODIUM -> CommonTransformer.isShadowPass(parameters, name);
            case DH_TERRAIN, DH_GENERIC, COMPOSITE, COMPUTE -> false;
        };
    }

    public record Binding(int location, int distance, IrisClipUniforms.Space space) {
        public static final Binding NONE = new Binding(-1, -1, IrisClipUniforms.Space.CLIP);

        public void upload() {
            IrisClipUniforms.upload(location, distance, space);
        }
    }

    public record DistantBinding(Binding clipping, int depth) {
    }

    public static final class DistantScope implements AutoCloseable {
        private boolean closed;

        private DistantScope() {
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            distantScopes--;
            IrisClipUniforms.release();
        }
    }
}
