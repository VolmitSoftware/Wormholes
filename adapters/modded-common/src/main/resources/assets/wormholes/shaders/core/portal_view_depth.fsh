#version 330
#extension GL_ARB_separate_shader_objects : require
uniform sampler2D Sampler0;
layout(std140) uniform Portal { vec4 ClipPlane; vec4 TargetSize; vec4 DepthTransform; };
#ifdef DIRECT_DEPTH
#include <minecraft:dynamictransforms.glsl>
#include <wormholes:portal_capture.glsl>
layout(location = 2) in vec3 capture;
layout(location = 3) in vec2 corner;
uniform sampler2D Sampler1;
#define ContentToRoot TextureMat
#else
layout(std140) uniform ViewDepth { mat4 ContentToRoot; };
#endif
layout(location = 0) out vec4 fragColor;
layout(location = 0) in float portalClipDistance;
layout(location = 1) in vec2 portalDepth;
void main() {
    if (portalClipDistance > 0.0) discard;
    float aperture = (portalDepth.x / portalDepth.y) * DepthTransform.x + DepthTransform.y;
    if (aperture < 0.0) discard;
#ifdef DIRECT_DEPTH
    // A scaled world viewport still samples the entire capture.
    vec2 uv = ModelOffset.x > 0.5 ? gl_FragCoord.xy / ModelOffset.yz
        : portalCaptureUV(capture, corner, vec2(textureSize(Sampler0, 0)));
    // Only replace samples still owned by this opening after the world's transparent pass.
    if (abs(texture(Sampler1, gl_FragCoord.xy / vec2(textureSize(Sampler1, 0))).r - min(aperture, 1.0)) > 0.000001) discard;
#else
    vec2 uv = (gl_FragCoord.xy - TargetSize.zw) / TargetSize.xy;
#endif
    float stored = texture(Sampler0, uv).r;
    fragColor = vec4(0.0);
    if (stored == 0.0) {
        gl_FragDepth = 0.0;
        return;
    }
    vec4 root = ContentToRoot * vec4(uv * 2.0 - 1.0, (stored - DepthTransform.y) / DepthTransform.x, 1.0);
    gl_FragDepth = clamp((root.z / root.w) * DepthTransform.x + DepthTransform.y, 0.0, 1.0);
}
