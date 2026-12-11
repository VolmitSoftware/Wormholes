#version 330
#extension GL_ARB_separate_shader_objects : require
#include <wormholes:merged_frame.glsl>
#ifdef ROOT_FEATHER
// The layer depth the owner pass wrote: a root feather passes where its aperture is at least as near, as the layer's depth test would.
uniform sampler2D LayerDepth;
#else
// The parent level's owners: a nested feather stays on its parent's pixels.
uniform sampler2D Owner;
#endif
layout(location = 0) out vec4 fragColor;
layout(location = 0) in float portalClipDistance;
layout(location = 1) in vec2 portalDepth;
layout(location = 2) flat in int portalRow;
layout(location = 3) in float portalEdgeDistance;
void main() {
    if (portalClipDistance > 0.0) discard;
    vec4 depthTransform = projectionDepthTransform(portalRow);
    float depth = (portalDepth.x / portalDepth.y) * depthTransform.x + depthTransform.y;
    if (depth < 0.0) discard;
    float fragmentDepth = min(depth, 1.0);
#ifdef ROOT_FEATHER
    if (fragmentDepth < texelFetch(LayerDepth, ivec2(gl_FragCoord.xy), 0).r) discard;
#else
    if (int(texelFetch(Owner, ivec2(gl_FragCoord.xy), 0).r) != projectionParent(portalRow) + 1) discard;
    gl_FragDepth = fragmentDepth;
#endif
    vec4 feather = projectionFeather(portalRow);
    float alpha = 1.0 - smoothstep(0.0, feather.w, -portalEdgeDistance);
    if (alpha <= 0.0) discard;
    fragColor = vec4(feather.rgb, alpha);
}
