#version 330
#extension GL_ARB_separate_shader_objects : require
layout(std140) uniform Coating { vec4 CoatingBase; vec4 CoatingWeight; };
layout(location = 0) out vec4 fragColor;
#ifdef PORTAL_STENCIL
layout(location = 1) in vec3 portalViewPosition;
#else
layout(std140) uniform Portal { vec4 ClipPlane; vec4 TargetSize; vec4 DepthTransform; };
layout(location = 0) in float portalClipDistance;
layout(location = 1) in vec2 portalDepth;
layout(location = 3) in vec3 portalViewPosition;
#endif
void main() {
#ifndef PORTAL_STENCIL
    if (portalClipDistance > 0.0) discard;
    float depth = (portalDepth.x / portalDepth.y) * DepthTransform.x + DepthTransform.y;
#ifdef PORTAL_DEPTH_FORWARD
    if (depth > 1.0) discard;
    gl_FragDepth = max(depth, 0.0);
#else
    if (depth < 0.0) discard;
    gl_FragDepth = min(depth, 1.0);
#endif
#endif
    vec3 normal = normalize(cross(dFdx(portalViewPosition), dFdy(portalViewPosition)));
    float facing = min(abs(dot(normal, normalize(-portalViewPosition))), 1.0);
    float reflectance = CoatingWeight.x;
    float schlick = reflectance + (1.0 - reflectance) * pow(1.0 - facing, 5.0);
    fragColor = vec4(CoatingBase.rgb, 1.0 - mix(reflectance, schlick, CoatingWeight.y));
}
