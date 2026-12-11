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
    if ((portalDepth.x / portalDepth.y) * depthTransform.x + depthTransform.y < 0.0) discard;
    vec2 uv = gl_FragCoord.xy / vec2(textureSize(Sampler0, 0));
    float stored = texture(Sampler0, uv).r;
    fragColor = vec4(0.0);
    if (stored == 0.0) {
        gl_FragDepth = 0.0;
        return;
    }
    vec4 root = projectionDepthToRoot(ProjectionDrawRow.x) * vec4(uv * 2.0 - 1.0, (stored - depthTransform.y) / depthTransform.x, 1.0);
    gl_FragDepth = clamp((root.z / root.w) * depthTransform.x + depthTransform.y, 0.0, 1.0);
}
