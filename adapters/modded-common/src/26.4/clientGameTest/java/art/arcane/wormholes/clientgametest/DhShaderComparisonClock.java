package art.arcane.wormholes.clientgametest;

import net.irisshaders.iris.pipeline.transform.ShaderResourceLayout;
import net.irisshaders.iris.uniforms.SystemTimeUniforms;
import net.irisshaders.iris.uniforms.buffer.FrameUniforms;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.Level;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL31C;
import org.lwjgl.opengl.GL32C;
import org.lwjgl.system.MemoryStack;

import java.nio.FloatBuffer;

public final class DhShaderComparisonClock {
    private static float phase = Float.NaN;
    private static int mainUploads;
    private static int portalUploads;

    private DhShaderComparisonClock() {
    }

    public static void capture() {
        if (!Float.isNaN(phase)) {
            throw new IllegalStateException("DH shader comparison clock is already captured");
        }
        float captured = SystemTimeUniforms.TIMER.getFrameTimeCounter();
        if (!Float.isFinite(captured)) {
            throw new AssertionError("DH comparison received a non-finite shader phase");
        }
        mainUploads = 0;
        portalUploads = 0;
        phase = captured;
        System.out.println("WORMHOLES_DH_SHADER_COMPARISON_PHASE " + phase);
    }

    public static float phase() {
        return phase;
    }

    public static float release() {
        phase = Float.NaN;
        return SystemTimeUniforms.TIMER.getFrameTimeCounter();
    }

    public static void uploaded(int program, FrameUniforms frame) {
        Minecraft minecraft = Minecraft.getInstance();
        if (Float.isNaN(phase) || minecraft.level == null || !minecraft.level.dimension().equals(Level.END)) {
            return;
        }
        float actual;
        int location = GL20C.glGetUniformLocation(program, "frameTimeCounter");
        if (location >= 0) {
            actual = GL20C.glGetUniformf(program, location);
        } else {
            int block = GL31C.glGetUniformBlockIndex(program, ShaderResourceLayout.FRAME_BLOCK);
            ShaderResourceLayout.Uniform member = frame == null ? null : frame.getLayout().uniforms().get("frameTimeCounter");
            if (block == GL31C.GL_INVALID_INDEX || member == null) {
                return;
            }
            int binding = GL31C.glGetActiveUniformBlocki(program, block, GL31C.GL_UNIFORM_BLOCK_BINDING);
            int buffer = GL30C.glGetIntegeri(GL31C.GL_UNIFORM_BUFFER_BINDING, binding);
            long start = GL32C.glGetInteger64i(GL31C.GL_UNIFORM_BUFFER_START, binding);
            actual = boundFloat(buffer, start + member.offset());
        }
        if (Math.abs(actual - phase) > 0.0001F) {
            throw new AssertionError("Actual End shader program has a different comparison phase: program=" + program
                + " expected=" + phase + " actual=" + actual);
        }
        if (minecraft.player.level() == minecraft.level) {
            mainUploads++;
        } else {
            portalUploads++;
        }
    }

    private static float boundFloat(int buffer, long offset) {
        int previous = GL11C.glGetInteger(GL31C.GL_COPY_READ_BUFFER);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            FloatBuffer value = stack.mallocFloat(1);
            GL15C.glBindBuffer(GL31C.GL_COPY_READ_BUFFER, buffer);
            GL15C.glGetBufferSubData(GL31C.GL_COPY_READ_BUFFER, offset, value);
            return value.get(0);
        } finally {
            GL15C.glBindBuffer(GL31C.GL_COPY_READ_BUFFER, previous);
        }
    }

    public static void verify(boolean portal) {
        if (Float.isNaN(phase)) {
            return;
        }
        int uploads = portal ? portalUploads : mainUploads;
        if (uploads == 0) {
            throw new AssertionError("DH comparison has no actual shader phase upload proof: portal=" + portal);
        }
        System.out.println("WORMHOLES_DH_SHADER_PHASE_UPLOAD_PASS portal=" + portal + " phase=" + phase + " uploads=" + uploads);
    }

    public static boolean advancing(float previous) {
        return Float.isNaN(phase) && SystemTimeUniforms.TIMER.getFrameTimeCounter() > previous;
    }
}
