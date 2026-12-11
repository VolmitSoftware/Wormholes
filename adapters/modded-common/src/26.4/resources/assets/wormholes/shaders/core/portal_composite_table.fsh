#version 330
#extension GL_ARB_separate_shader_objects : require
#include <wormholes:projection_table.glsl>
uniform sampler2D Sampler0;
layout(push_constant) uniform ProjectionDraw { ivec4 ProjectionDrawRow; };
layout(location = 0) out vec4 fragColor;
layout(location = 0) in float portalClipDistance;
layout(location = 1) in vec2 portalDepth;
void main() {
    if (portalClipDistance > 0.0) discard;
    vec4 depthTransform = projectionDepthTransform(ProjectionDrawRow.x);
    float depth = (portalDepth.x / portalDepth.y) * depthTransform.x + depthTransform.y;
    if (depth < 0.0) discard;
    gl_FragDepth = min(depth, 1.0);
    fragColor = texture(Sampler0, gl_FragCoord.xy / vec2(textureSize(Sampler0, 0)));
}
