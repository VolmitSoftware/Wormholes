#version 330
#extension GL_ARB_separate_shader_objects : require
#include <wormholes:projection_table.glsl>
layout(push_constant) uniform ProjectionDraw { ivec4 ProjectionDrawRow; };
layout(location = 0) out vec4 fragColor;
layout(location = 0) in float portalClipDistance;
layout(location = 1) in vec2 portalDepth;
layout(location = 2) in float portalEdgeDistance;
void main() {
    if (portalClipDistance > 0.0) discard;
    vec4 depthTransform = projectionDepthTransform(ProjectionDrawRow.x);
    float depth = (portalDepth.x / portalDepth.y) * depthTransform.x + depthTransform.y;
    if (depth < 0.0) discard;
    gl_FragDepth = min(depth, 1.0);
    vec4 feather = projectionFeather(ProjectionDrawRow.x);
    float alpha = 1.0 - smoothstep(0.0, feather.w, -portalEdgeDistance);
    if (alpha <= 0.0) discard;
    fragColor = vec4(feather.rgb, alpha);
}
