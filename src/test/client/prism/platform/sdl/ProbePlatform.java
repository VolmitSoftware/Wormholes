package prism;

import art.arcane.wormholes.modded.client.render.ClientPortalRenderer;
import org.lwjgl.sdl.SDLMouse;
import org.lwjgl.sdl.SDLVideo;

final class ProbePlatform {
    static boolean hidden(long window) {
        long flags = SDLVideo.SDL_GetWindowFlags(window);
        return (flags & SDLVideo.SDL_WINDOW_HIDDEN) != 0 && (flags & SDLVideo.SDL_WINDOW_INPUT_FOCUS) == 0
            && !SDLVideo.SDL_GetWindowMouseGrab(window) && !SDLMouse.SDL_GetWindowRelativeMouseMode(window);
    }

    static boolean shaded() {
        return ClientPortalRenderer.instance().streamedShadingActive();
    }
}
