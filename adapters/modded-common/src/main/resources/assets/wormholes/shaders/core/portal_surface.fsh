#version 330
#extension GL_ARB_separate_shader_objects : require
uniform sampler2D Sampler0;
layout(std140) uniform Portal { vec4 ClipPlane; vec4 TargetSize; vec4 DepthTransform; };
layout(std140) uniform Surface { vec4 SurfaceCorner; vec4 SurfaceU; vec4 SurfaceV; };
layout(location = 0) out vec4 fragColor;
layout(location = 0) in float portalClipDistance;
layout(location = 1) in vec2 portalDepth;
layout(location = 4) in vec3 portalSurfacePosition;
void main() {
    if (portalClipDistance > 0.0) discard;
    float depth = (portalDepth.x / portalDepth.y) * DepthTransform.x + DepthTransform.y;
#ifdef PORTAL_DEPTH_FORWARD
    if (depth > 1.0) discard;
    gl_FragDepth = max(depth, 0.0);
#else
    if (depth < 0.0) discard;
    gl_FragDepth = min(depth, 1.0);
#endif
    vec3 offset = portalSurfacePosition - SurfaceCorner.xyz;
    fragColor = vec4(texture(Sampler0, vec2(dot(offset, SurfaceU.xyz), dot(offset, SurfaceV.xyz))).rgb, 1.0);
}
