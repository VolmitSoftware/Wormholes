import com.mojang.renderpearl.backend.opengl.GlPipelineRecompiler;
import org.joml.Matrix4f;

import java.util.Locale;
import java.util.Map;

import static org.lwjgl.opengl.GL33C.*;

final class GlRaster implements AutoCloseable {
    private static final int W = 257;
    private static final int H = 191;
    private final int frame = glGenFramebuffers();
    private final int vao = glGenVertexArrays();
    private final int source = glGenTextures();
    private final int color = glGenTextures();
    private final int depth = glGenTextures();
    private final int vertices = glGenBuffers();
    private final int[] buffers = {glGenBuffers(), glGenBuffers(), glGenBuffers()};
    private final float[] pixels = new float[W * H];
    private final float[] z = new float[W * H];

    GlRaster() {
        // Odd dimensions make the middle tap land exactly on the optical axis.
        for (int i = 0; i < pixels.length; i++) pixels[i] = i + 1;
        glBindTexture(GL_TEXTURE_2D, source);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_R32F, W, H, 0, GL_RED, GL_FLOAT, pixels);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
        glBindFramebuffer(GL_FRAMEBUFFER, frame);
        glBindTexture(GL_TEXTURE_2D, color);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_R32F, W, H, 0, GL_RED, GL_FLOAT, 0L);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, color, 0);
        glBindTexture(GL_TEXTURE_2D, depth);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_DEPTH_COMPONENT32F, W, H, 0, GL_DEPTH_COMPONENT, GL_FLOAT, 0L);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_TEXTURE_2D, depth, 0);
        if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) throw new AssertionError("Framebuffer");
        glBindTexture(GL_TEXTURE_2D, source);
        glViewport(0, 0, W, H);
        glEnable(GL_DEPTH_TEST);
        glDepthFunc(GL_ALWAYS);
        glBindVertexArray(vao);
        glBindBuffer(GL_ARRAY_BUFFER, vertices);
        glBufferData(GL_ARRAY_BUFFER, new float[]{-1,-1,0, 0,0,  1,-1,0, 1,0,  1,1,0, 1,1,  -1,1,0, 0,1}, GL_STATIC_DRAW);
        glVertexAttribPointer(0, 3, GL_FLOAT, false, 20, 0L);
        glVertexAttribPointer(1, 2, GL_FLOAT, false, 20, 12L);
        glEnableVertexAttribArray(0);
        glEnableVertexAttribArray(1);
    }

    private static String uniform(Map<String, Integer> slots, String name) {
        if (slots.isEmpty()) return name;
        return String.format(Locale.ROOT, GlPipelineRecompiler.UNIFORM_FORMAT_STRING, 0, slots.get(name));
    }

    private void block(int program, String name, int index, float[] data) {
        int block = glGetUniformBlockIndex(program, name);
        if (block < 0) throw new AssertionError("Missing " + name);
        glUniformBlockBinding(program, block, index);
        glBindBuffer(GL_UNIFORM_BUFFER, buffers[index]);
        glBufferData(GL_UNIFORM_BUFFER, data, GL_DYNAMIC_DRAW);
        glBindBufferBase(GL_UNIFORM_BUFFER, index, buffers[index]);
    }

    int test(int program, Map<String, Integer> slots, boolean legacy, boolean history) {
        glUseProgram(program);
        glUniform1i(glGetUniformLocation(program, uniform(slots, "Sampler0")), 0);
        Matrix4f identity = new Matrix4f();
        int total = 0;
        for (float tilt : new float[]{0, .4f, -.68f, .8f}) {
            Matrix4f model = new Matrix4f().m00(.7f).m11(.62f).m03(tilt).m32(.125f);
            if (legacy) {
                glUniformMatrix4fv(glGetUniformLocation(program, "ProjMat"), false, identity.get(new float[16]));
                glUniformMatrix4fv(glGetUniformLocation(program, "ModelViewMat"), false, model.get(new float[16]));
                glUniform4f(glGetUniformLocation(program, "TargetSize"), W, H, 0, 0);
            } else {
                block(program, uniform(slots, "Projection"), 0, identity.get(new float[16]));
                float[] dynamic = model.get(new float[40]);
                identity.get(dynamic, 16);
                dynamic[35] = 1;
                dynamic[36] = 1;
                dynamic[37] = W;
                dynamic[38] = H;
                block(program, uniform(slots, "DynamicTransforms"), 1, dynamic);
                if (!history) block(program, uniform(slots, "Portal"), 2,
                    new float[]{0,0,0,0, W,H,0,0, .5f,.5f,0,0});
            }
            glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
            glDrawArrays(GL_TRIANGLE_FAN, 0, 4);
            glReadPixels(0, 0, W, H, GL_RED, GL_FLOAT, pixels);
            glReadPixels(0, 0, W, H, GL_DEPTH_COMPONENT, GL_FLOAT, z);
            int error = glGetError();
            if (error != GL_NO_ERROR) throw new AssertionError("OpenGL " + error);
            int drawn = 0;
            for (int i = 0; i < pixels.length; i++) {
                double x = (i % W + .5) * 2 / W - 1;
                double y = (i / W + .5) * 2 / H - 1;
                // Invert x = 0.7 * localX / (1 + tilt * localX) to get the reference coverage.
                double inverseW = 1 - tilt * x / .7;
                double edge = Math.max(Math.abs(x / .7), Math.abs(y / .62)) - inverseW;
                if (Math.abs(edge) < .0001) continue;
                if (edge > 0) {
                    if (pixels[i] != 0) throw new AssertionError("Leak at " + i);
                    continue;
                }
                if (pixels[i] != i + 1) throw new AssertionError("Texel " + i + " got " + pixels[i]);
                double expected = .5 + .0625 * inverseW;
                if (!(Math.abs(z[i] - expected) < .00001)) throw new AssertionError("Depth " + z[i] + " expected " + expected);
                drawn++;
            }
            if (drawn < 100) throw new AssertionError("Empty aperture");
            total += drawn;
        }
        glUseProgram(0);
        return total;
    }

    @Override
    public void close() {
        glDeleteFramebuffers(frame);
        glDeleteVertexArrays(vao);
        glDeleteTextures(new int[]{source, color, depth});
        glDeleteBuffers(vertices);
        glDeleteBuffers(buffers);
    }
}
