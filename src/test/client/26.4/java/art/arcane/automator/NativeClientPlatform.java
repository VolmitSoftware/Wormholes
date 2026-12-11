package art.arcane.automator;

import com.google.gson.JsonObject;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.textures.GpuTexture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import org.lwjgl.sdl.SDLKeycode;
import org.lwjgl.sdl.SDLMouse;
import org.lwjgl.sdl.SDLScancode;
import org.lwjgl.sdl.SDLVideo;

final class NativeClientPlatform {
    static final String NEXT_SIGN_LINE_KEY = "enter";

    private NativeClientPlatform() {
    }

    static boolean visible(AbstractWidget widget) {
        return widget.isVisible();
    }

    static int signLine(Screen screen) {
        int line = 0;
        for (GuiEventListener child : screen.children()) {
            if (child instanceof EditBox box) {
                if (box == screen.getFocused()) {
                    return line;
                }
                line++;
            }
        }
        return -1;
    }

    static void copyTextureToBuffer(GpuTexture texture, GpuBuffer buffer, Runnable done) {
        RenderSystem.getDevice().createCommandEncoder().copyTextureToBuffer(texture, buffer, 0L, 0);
        RenderSystem.queueFencedTask(done);
    }

    static KeyEvent keyEvent(String key) {
        return switch (key) {
            case "enter" -> new KeyEvent(SDLScancode.SDL_SCANCODE_RETURN, SDLKeycode.SDLK_RETURN, 0, false);
            case "escape" -> new KeyEvent(SDLScancode.SDL_SCANCODE_ESCAPE, SDLKeycode.SDLK_ESCAPE, 0, false);
            case "tab" -> new KeyEvent(SDLScancode.SDL_SCANCODE_TAB, SDLKeycode.SDLK_TAB, 0, false);
            case "up" -> new KeyEvent(SDLScancode.SDL_SCANCODE_UP, SDLKeycode.SDLK_UP, 0, false);
            case "down" -> new KeyEvent(SDLScancode.SDL_SCANCODE_DOWN, SDLKeycode.SDLK_DOWN, 0, false);
            case "home" -> new KeyEvent(SDLScancode.SDL_SCANCODE_HOME, SDLKeycode.SDLK_HOME, 0, false);
            case "end" -> new KeyEvent(SDLScancode.SDL_SCANCODE_END, SDLKeycode.SDLK_END, 0, false);
            case "backspace" -> new KeyEvent(SDLScancode.SDL_SCANCODE_BACKSPACE, SDLKeycode.SDLK_BACKSPACE, 0, false);
            case "select-all" -> new KeyEvent(SDLScancode.SDL_SCANCODE_A, SDLKeycode.SDLK_A,
                    SDLKeycode.SDL_KMOD_CTRL | SDLKeycode.SDL_KMOD_GUI, false);
            default -> throw new IllegalArgumentException("Unsupported GUI key " + key);
        };
    }

    static void appendWindowState(JsonObject result, Minecraft client) {
        long window = client.getWindow().handle();
        long flags = SDLVideo.SDL_GetWindowFlags(window);
        result.addProperty("windowVisible", (flags & SDLVideo.SDL_WINDOW_HIDDEN) == 0);
        result.addProperty("windowFocused", (flags & SDLVideo.SDL_WINDOW_INPUT_FOCUS) != 0);
        result.addProperty("windowMouseGrabbed", SDLVideo.SDL_GetWindowMouseGrab(window));
        result.addProperty("relativeMouseMode", SDLMouse.SDL_GetWindowRelativeMouseMode(window));
        result.addProperty("mouseGrabbed", client.mouseHandler.isMouseGrabbed() || SDLMouse.SDL_GetWindowRelativeMouseMode(window)
            || SDLVideo.SDL_GetWindowMouseGrab(window));
    }
}
