#version 330
#extension GL_ARB_separate_shader_objects : require
#include <wormholes:merged_frame.glsl>
#ifdef ROOT_COATING
// The layer depth the owner pass wrote: a root coating passes where its aperture is at least as near, as the root feather does.
uniform sampler2D LayerDepth;
#else
// The parent level's owners: a nested coating stays on its parent's pixels.
uniform sampler2D Owner;
#endif
layout(std140) uniform Coating { vec4 CoatingBase; vec4 CoatingWeight; };
layout(location = 0) out vec4 fragColor;
layout(location = 0) in float portalClipDistance;
layout(location = 1) in vec2 portalDepth;
layout(location = 2) flat in int portalRow;
layout(location = 4) in vec3 portalViewPosition;
void main() {
    if (portalClipDistance > 0.0) discard;
    vec4 depthTransform = projectionDepthTransform(portalRow);
    float depth = (portalDepth.x / portalDepth.y) * depthTransform.x + depthTransform.y;
    if (depth < 0.0) discard;
    float fragmentDepth = min(depth, 1.0);
#ifdef ROOT_COATING
    if (fragmentDepth < texelFetch(LayerDepth, ivec2(gl_FragCoord.xy), 0).r) discard;
#else
    if (int(texelFetch(Owner, ivec2(gl_FragCoord.xy), 0).r) != projectionParent(portalRow) + 1) discard;
    gl_FragDepth = fragmentDepth;
#endif
    vec3 normal = normalize(cross(dFdx(portalViewPosition), dFdy(portalViewPosition)));
    float facing = min(abs(dot(normal, normalize(-portalViewPosition))), 1.0);
    float grazing = pow(1.0 - facing, 5.0);
    float opacity = CoatingWeight.x;
    // A mirror's reflection gains toward grazing angles; a window's tint thickens.
    float alpha = CoatingWeight.z > 0.5 ? opacity * (1.0 - CoatingWeight.y * grazing) : opacity + (1.0 - opacity) * CoatingWeight.y * grazing;
    fragColor = vec4(CoatingBase.rgb, alpha);
}
