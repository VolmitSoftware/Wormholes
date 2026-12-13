#version 330
#extension GL_ARB_separate_shader_objects : require
uniform sampler2D InSampler;
layout(std140) uniform PackRegion { vec4 Region; };
layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;
// A pack's depth read from the region it drew its scene in (Region: scale xy, offset zw) back at full resolution. The probe
// variant also marks in colour every pixel the pack drew anything at.
void main() {
    float depth = texture(InSampler, texCoord * Region.xy + Region.zw).r;
    gl_FragDepth = depth;
#ifdef PACK_REGION_PROBE
    fragColor = vec4(depth == 0.0 ? 0.0 : 1.0);
#else
    fragColor = vec4(0.0);
#endif
}
