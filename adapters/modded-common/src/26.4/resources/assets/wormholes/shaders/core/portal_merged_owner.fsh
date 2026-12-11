#version 330
#extension GL_ARB_separate_shader_objects : require
#include <wormholes:merged_frame.glsl>
#ifdef PARENT_OWNER
uniform sampler2D ParentOwner;
#endif
layout(location = 0) out vec4 fragColor;
layout(location = 0) in float portalClipDistance;
layout(location = 1) in vec2 portalDepth;
layout(location = 2) flat in int portalRow;
void main() {
    if (portalClipDistance > 0.0) discard;
    vec4 depthTransform = projectionDepthTransform(portalRow);
    float depth = (portalDepth.x / portalDepth.y) * depthTransform.x + depthTransform.y;
    if (depth < 0.0) discard;
#ifdef PARENT_OWNER
    if (int(texelFetch(ParentOwner, ivec2(gl_FragCoord.xy), 0).r) != projectionParent(portalRow) + 1) discard;
#endif
    gl_FragDepth = min(depth, 1.0);
    fragColor = vec4(float(portalRow + 1), 0.0, 0.0, 0.0);
}
