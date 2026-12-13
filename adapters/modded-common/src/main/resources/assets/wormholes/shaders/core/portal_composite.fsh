#version 330
#extension GL_ARB_separate_shader_objects : require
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
    vec2 uv = (gl_FragCoord.xy - TargetSize.zw) / TargetSize.xy;
    fragColor = texture(Sampler0, uv);
#ifdef PORTAL_MOTION
    // Carry the unclipped scene depth through the opaque HDR layer. A clear texel is sky.
    float stored = texture(Sampler1, uv).r;
    vec4 root = ContentToRoot * vec4(uv * 2.0 - 1.0, (stored - DepthTransform.y) / DepthTransform.x, 1.0);
    float scene = stored == 0.0 ? 0.0 : clamp((root.z / root.w) * DepthTransform.x + DepthTransform.y, 0.0, 1.0);
    fragColor.a = -2.0 - 32768.0 * scene;
#endif
}
