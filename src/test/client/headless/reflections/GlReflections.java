package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.wormholes.modded.client.render.stencil.PortalViewSelection.Window;
import art.arcane.wormholes.test.OffscreenGl;

import java.util.Arrays;

import static org.lwjgl.opengl.GL33C.*;

/** Compare full copies with the packaged layer bounds. No game, drawable, sound device or server. */
public final class GlReflections implements AutoCloseable {
    private static final int DEPTH = 6;
    private static final int COLOR_DEPTH = GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT | GL_STENCIL_BUFFER_BIT;
    private final int program = glCreateProgram();
    private final int vao = glGenVertexArrays();
    private final Target[] layers = new Target[DEPTH];
    private final Target home = new Target(641, 359);
    private final Target world;
    private long copied;
    private long composite;
    private boolean bounded;

    private static final class Target implements AutoCloseable {
        final int fbo = glGenFramebuffers();
        final int color = glGenTextures();
        final int depth = glGenTextures();
        final LayerRegion full;
        final int w, h;

        Target(int w, int h) {
            this.w = w;
            this.h = h;
            full = new LayerRegion(0, 0, w, h);
            glBindFramebuffer(GL_FRAMEBUFFER, fbo);
            glBindTexture(GL_TEXTURE_2D, color);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, 0L);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, color, 0);
            glBindTexture(GL_TEXTURE_2D, depth);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_DEPTH32F_STENCIL8, w, h, 0, GL_DEPTH_STENCIL, GL_FLOAT_32_UNSIGNED_INT_24_8_REV, 0L);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_DEPTH_STENCIL_ATTACHMENT, GL_TEXTURE_2D, depth, 0);
            if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) throw new AssertionError("FBO");
        }

        void clear(float red, float green, float blue, double z, int stencil) {
            glBindFramebuffer(GL_FRAMEBUFFER, fbo);
            glDisable(GL_SCISSOR_TEST);
            glClearColor(red, green, blue, 1);
            glClearDepth(z);
            glClearStencil(stencil);
            glClear(COLOR_DEPTH);
        }

        @Override public void close() {
            glDeleteFramebuffers(fbo);
            glDeleteTextures(color);
            glDeleteTextures(depth);
        }
    }

    private GlReflections(int w, int h) {
        world = new Target(w, h);
        layers[0] = new Target(home.w, home.h);
        for (int i = 1; i < layers.length; ++i) layers[i] = new Target(w, h);
        stage(GL_VERTEX_SHADER, """
            out vec2 uv;
            void main() {
                uv = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
                gl_Position = vec4(uv * 2 - 1, 0, 1);
            }
            """);
        stage(GL_FRAGMENT_SHADER, """
            uniform sampler2D src;
            uniform vec4 opening;
            uniform bool mark;
            in vec2 uv;
            out vec4 frag;
            void main() {
                vec2 p = uv * 2 - 1;
                if (mark && (any(lessThan(p, opening.xy)) || any(greaterThan(p, opening.zw)) || p.x + p.y > 1.3)) discard;
                frag = texture(src, uv);
            }
            """);
        glLinkProgram(program);
        if (glGetProgrami(program, GL_LINK_STATUS) == GL_FALSE) throw new AssertionError(glGetProgramInfoLog(program));
        glUseProgram(program);
        glBindVertexArray(vao);
        glEnable(GL_STENCIL_TEST);
        glEnable(GL_DEPTH_TEST);
        glDepthFunc(GL_GEQUAL);
    }

    private void stage(int type, String source) {
        int shader = glCreateShader(type);
        glShaderSource(shader, "#version 330 core\n" + source);
        glCompileShader(shader);
        if (glGetShaderi(shader, GL_COMPILE_STATUS) == GL_FALSE) throw new AssertionError(glGetShaderInfoLog(shader));
        glAttachShader(program, shader);
        glDeleteShader(shader);
    }

    private void copy(Target from, Target to, LayerRegion area, int mask) {
        glDisable(GL_SCISSOR_TEST);
        glBindFramebuffer(GL_READ_FRAMEBUFFER, from.fbo);
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, to.fbo);
        boolean scaled = from.w != to.w || from.h != to.h;
        if (scaled && mask != GL_STENCIL_BUFFER_BIT) throw new AssertionError("Unexpected scaling");
        LayerRegion src = scaled ? from.full : area;
        LayerRegion dst = scaled ? to.full : area;
        glBlitFramebuffer(src.left(), src.bottom(), src.right(), src.top(), dst.left(), dst.bottom(), dst.right(), dst.top(), mask, GL_NEAREST);
        copied += (long) dst.width() * dst.height() * (mask == COLOR_DEPTH ? 2 : 1);
    }

    private void draw(Target target, Target texture, int reference, LayerRegion scissor, Window mark) {
        glBindFramebuffer(GL_FRAMEBUFFER, target.fbo);
        glViewport(0, 0, target.w, target.h);
        glEnable(GL_SCISSOR_TEST);
        glScissor(scissor.left(), scissor.bottom(), scissor.width(), scissor.height());
        glBindTexture(GL_TEXTURE_2D, texture.color);
        glStencilFunc(GL_EQUAL, reference, 255);
        glStencilOp(GL_KEEP, GL_KEEP, mark == null ? GL_KEEP : GL_INCR);
        glUniform1i(glGetUniformLocation(program, "mark"), mark == null ? 0 : 1);
        if (mark != null) {
            glUniform4f(glGetUniformLocation(program, "opening"), (float) mark.minX(), (float) mark.minY(),
                (float) mark.maxX(), (float) mark.maxY());
            glColorMask(false, false, false, false);
        } else {
            glDisable(GL_DEPTH_TEST);
            composite += (long) scissor.width() * scissor.height();
        }
        glDrawArrays(GL_TRIANGLES, 0, 3);
        glEnable(GL_DEPTH_TEST);
        glColorMask(true, true, true, true);
    }

    private void reflect(int d, LayerRegion saved, double x, double y, double radius, int side) {
        Target layer = layers[d];
        Window opening = new Window(Math.max(-1, x - radius), Math.max(-1, y - radius),
            Math.min(1, x + radius), Math.min(1, y + radius));
        LayerRegion mark = bounded ? saved.mark(opening, layer.w, layer.h) : layer.full;
        if (d == 0) {
            glBindFramebuffer(GL_FRAMEBUFFER, layer.fbo);
            glDisable(GL_SCISSOR_TEST);
            glClearStencil(0);
            glClear(GL_STENCIL_BUFFER_BIT);
        } else {
            copy(layers[d - 1], layer, mark, GL_STENCIL_BUFFER_BIT);
        }
        draw(layer, world, d, mark, opening);
        world.clear((d + 1f) / 7, side, .25f, .1, 0);
        if (d + 1 < DEPTH) {
            LayerRegion area = mark.sampled(layer.w, layer.h, world.w, world.h);
            copy(world, layers[d + 1], area, COLOR_DEPTH);
            reflect(d + 1, area, x, y, radius * .63, side);
        }
        draw(layer, d + 1 == DEPTH ? world : layers[d + 1], d + 1, mark, null);
    }

    private int[] frame(double x, boolean bounded) {
        this.bounded = bounded;
        // Poison unused pixels, including the next reference, to expose reads from a previous branch.
        for (int d = 0; d < DEPTH; d++) layers[d].clear(1, 0, 1, .95, d + 1);
        home.clear(0, 0, .75f, .1, 0);
        glEnable(GL_SCISSOR_TEST);
        glScissor(211, 95, 71, 196);
        glClearDepth(.9);
        glClear(GL_DEPTH_BUFFER_BIT);
        copy(home, layers[0], home.full, COLOR_DEPTH);
        reflect(0, home.full, x, -.17, .38, 0);
        reflect(0, home.full, -x, .31, .29, 1);
        copy(layers[0], home, home.full, COLOR_DEPTH);
        glBindFramebuffer(GL_FRAMEBUFFER, home.fbo);
        int[] pixels = new int[3 * home.w * home.h];
        int[] data = new int[home.w * home.h];
        glReadPixels(0, 0, home.w, home.h, GL_RGBA, GL_UNSIGNED_BYTE, data);
        System.arraycopy(data, 0, pixels, 0, data.length);
        glReadPixels(0, 0, home.w, home.h, GL_DEPTH_COMPONENT, GL_FLOAT, data);
        System.arraycopy(data, 0, pixels, data.length, data.length);
        glReadPixels(0, 0, home.w, home.h, GL_STENCIL_INDEX, GL_UNSIGNED_INT, data);
        System.arraycopy(data, 0, pixels, 2 * data.length, data.length);
        int error = glGetError();
        if (error != GL_NO_ERROR) throw new AssertionError("GL " + error);
        return pixels;
    }

    private void compare() {
        long full = 0, reduced = 0, allDraws = 0, clipped = 0;
        for (double x : new double[]{-.98, -.65, -.21, .15, .50, .91}) {
            copied = composite = 0;
            int[] expected = frame(x, false);
            full += copied;
            allDraws += composite;
            copied = composite = 0;
            int[] actual = frame(x, true);
            int i = Arrays.mismatch(expected, actual);
            if (i != -1) throw new AssertionError("At " + x + " sample " + i + " full " + expected[i] + " bounded " + actual[i]);
            if (Arrays.stream(actual, 0, home.w * home.h).distinct().count() < 10) throw new AssertionError("Missing reflections");
            reduced += copied;
            clipped += composite;
        }
        if (reduced >= full || clipped >= allDraws) throw new AssertionError("No region savings");
        System.out.println("LAYERS " + world.w + "x" + world.h + " pixels " + 6 * home.w * home.h
            + " copy " + full + " -> " + reduced + " composite " + allDraws + " -> " + clipped);
    }

    @Override public void close() {
        home.close();
        world.close();
        for (Target layer : layers) layer.close();
        glDeleteProgram(program);
        glDeleteVertexArrays(vao);
    }

    public static void main(String[] args) throws Exception {
        OffscreenGl.run(() -> {
            for (int w : new int[]{641, 481, 321}) {
                try (var test = new GlReflections(w, w * 359 / 641)) {
                    test.compare();
                }
            }
        });
    }
}
