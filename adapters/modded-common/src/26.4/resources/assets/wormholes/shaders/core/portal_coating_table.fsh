#version 330
#extension GL_ARB_separate_shader_objects : require
#include <wormholes:projection_table.glsl>
layout(std140) uniform Coating { vec4 CoatingBase; vec4 CoatingWeight; };
layout(push_constant) uniform ProjectionDraw { ivec4 ProjectionDrawRow; };
layout(location = 0) out vec4 fragColor;
layout(location = 0) in float portalClipDistance;
layout(location = 1) in vec2 portalDepth;
layout(location = 3) in vec3 portalViewPosition;
void main() {
    if (portalClipDistance > 0.0) discard;
    vec4 depthTransform = projectionDepthTransform(ProjectionDrawRow.x);
    float depth = (portalDepth.x / portalDepth.y) * depthTransform.x + depthTransform.y;
    if (depth < 0.0) discard;
    gl_FragDepth = min(depth, 1.0);
    vec3 normal = normalize(cross(dFdx(portalViewPosition), dFdy(portalViewPosition)));
    float facing = min(abs(dot(normal, normalize(-portalViewPosition))), 1.0);
    float grazing = pow(1.0 - facing, 5.0);
    float opacity = CoatingWeight.x;
    // A mirror's reflection gains toward grazing angles; a window's tint thickens.
    float alpha = CoatingWeight.z > 0.5 ? opacity * (1.0 - CoatingWeight.y * grazing) : opacity + (1.0 - opacity) * CoatingWeight.y * grazing;
    fragColor = vec4(CoatingBase.rgb, alpha);
}
