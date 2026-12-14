#version 330
#extension GL_ARB_separate_shader_objects : require

layout(location = 0) out vec4 fragColor;

#ifdef PORTAL_HISTORY
#include <wormholes:portal_capture.glsl>
layout(location = 0) in vec2 corner;
layout(location = 1) in vec3 capture;
uniform sampler2D Sampler0;
#else
layout(location = 0) in vec2 portalDepth;
#endif
void main() {
#ifdef PORTAL_HISTORY
    vec2 uv = portalCaptureUV(capture, corner);
    fragColor = texture(Sampler0, uv);
#else
    float depth = portalDepth.x / portalDepth.y;
#if !WORMHOLES_DEPTH_IS_ZERO_TO_ONE
    depth = depth * 0.5 + 0.5;
#endif
    gl_FragDepth = clamp(depth, 0.0, 1.0);
    fragColor = vec4(0.0);
#endif
}
