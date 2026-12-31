package art.arcane.wormholes.modded.client.render.iris;

import com.mojang.logging.LogUtils;
import net.irisshaders.iris.pipeline.WorldRenderingPipeline;
import net.minecraft.client.renderer.LevelRenderer;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.lang.reflect.Field;

/**
 * The field Iris adds to {@link LevelRenderer} for the pipeline a level render draws with. Iris fills it when a render starts
 * and clears it at the end, also for the outer render when a layer draws with the same renderer.
 */
final class IrisRendererSlot {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String MISSING = "Iris's pipeline field of LevelRenderer is not accessible; with shaders off, a portal layer "
        + "that shares the current level renderer leaves it without a pipeline for the rest of the frame";
    private static final VarHandle PIPELINE = find();

    private IrisRendererSlot() {
    }

    static @Nullable WorldRenderingPipeline read(LevelRenderer renderer) {
        return PIPELINE == null ? null : (WorldRenderingPipeline) PIPELINE.get(renderer);
    }

    static void write(LevelRenderer renderer, @Nullable WorldRenderingPipeline pipeline) {
        if (PIPELINE != null) {
            PIPELINE.set(renderer, pipeline);
        }
    }

    private static @Nullable VarHandle find() {
        try {
            for (Field field : LevelRenderer.class.getDeclaredFields()) {
                // Mixin renames a unique field that clashes, so only the type identifies it.
                if (field.getType() == WorldRenderingPipeline.class) {
                    return MethodHandles.privateLookupIn(LevelRenderer.class, MethodHandles.lookup()).unreflectVarHandle(field);
                }
            }
            LOGGER.error(MISSING);
        } catch (IllegalAccessException | LinkageError | RuntimeException failure) {
            LOGGER.error(MISSING, failure);
        }
        return null;
    }
}
