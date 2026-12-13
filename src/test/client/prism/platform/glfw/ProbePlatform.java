package prism;

import org.lwjgl.glfw.GLFW;

final class ProbePlatform {
    static boolean hidden(long window) {
        return GLFW.glfwGetWindowAttrib(window, GLFW.GLFW_VISIBLE) == 0
            && GLFW.glfwGetWindowAttrib(window, GLFW.GLFW_FOCUSED) == 0
            && GLFW.glfwGetInputMode(window, GLFW.GLFW_CURSOR) != GLFW.GLFW_CURSOR_DISABLED;
    }

    static boolean shaded() {
        return false;
    }
}
