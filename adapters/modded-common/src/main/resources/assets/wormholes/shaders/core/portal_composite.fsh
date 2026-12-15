#version 330
#extension GL_ARB_separate_shader_objects : require
#ifdef PORTAL_DIRECT
#include <minecraft:dynamictransforms.glsl>
uniform sampler2D Sampler1;
#include <wormholes:portal_capture.glsl>
layout(location = 2) in vec3 capture;
layout(location = 3) in vec2 corner;
#endif
uniform sampler2D Sampler0;
#ifdef PORTAL_MOTION
uniform sampler2D Sampler1;
layout(std140) uniform ViewDepth { mat4 ContentToRoot; };
#endif
layout(std140) uniform Portal { vec4 ClipPlane; vec4 TargetSize; vec4 DepthTransform; };
layout(location = 0) out vec4 fragColor;
layout(location = 0) in float portalClipDistance;
layout(location = 1) in vec2 portalDepth;
void main() {
    if (portalClipDistance > 0.0) discard;
    float depth = (portalDepth.x / portalDepth.y) * DepthTransform.x + DepthTransform.y;
    if (depth < 0.0) discard;
    gl_FragDepth = min(depth, 1.0);
#ifdef PORTAL_DIRECT
    // A scaled world viewport still samples the entire capture.
    vec2 uv = ModelOffset.x > 0.5 ? gl_FragCoord.xy / ModelOffset.yz
        : portalCaptureUV(capture, corner, vec2(textureSize(Sampler0, 0)));
#else
    vec2 uv = (gl_FragCoord.xy - TargetSize.zw) / TargetSize.xy;
#endif
    fragColor = texture(Sampler0, uv);
#ifdef PORTAL_DIRECT
    if (ColorModulator.a == 0.0) {
        float stored = texture(Sampler1, uv).r;
        vec4 root = TextureMat * vec4(uv * 2.0 - 1.0, (stored - DepthTransform.y) / DepthTransform.x, 1.0);
        float scene = stored == 0.0 ? 0.0 : clamp((root.z / root.w) * DepthTransform.x + DepthTransform.y, 0.0, 1.0);
        // Leave the DH and foreign-dimension tags free. Fourth root keeps distant depth precise in half float.
        fragColor.a = -0.25 - 1.5 * sqrt(sqrt(scene));
    }
#endif
#ifdef PORTAL_MOTION
    // Carry the unclipped scene depth through the opaque HDR layer. A clear texel is sky.
    float stored = texture(Sampler1, uv).r;
    vec4 root = ContentToRoot * vec4(uv * 2.0 - 1.0, (stored - DepthTransform.y) / DepthTransform.x, 1.0);
    float scene = stored == 0.0 ? 0.0 : clamp((root.z / root.w) * DepthTransform.x + DepthTransform.y, 0.0, 1.0);
    fragColor.a = -2.0 - 32768.0 * scene;
#endif
}
