#version 330
#extension GL_ARB_separate_shader_objects : require
uniform sampler2D Sampler0;
layout(std140) uniform Resolve { mat4 SurfaceToClip; vec4 ViewArea; vec4 SurfaceSize; vec4 ResolveTarget; };
layout(location = 0) out vec4 fragColor;
void main() {
    vec4 clip = SurfaceToClip * vec4(gl_FragCoord.xy / SurfaceSize.xy, 0.0, 1.0);
    if (clip.w <= 0.0) discard;
    vec2 uv = clip.xy / clip.w * 0.5 + 0.5;
    vec2 pixel = uv * ResolveTarget.xy;
    // Texels the view did not draw this frame keep what they last captured.
    if (pixel.x < ViewArea.x || pixel.y < ViewArea.y || pixel.x > ViewArea.x + ViewArea.z || pixel.y > ViewArea.y + ViewArea.w) discard;
    fragColor = vec4(texture(Sampler0, uv).rgb, ResolveTarget.z);
}
