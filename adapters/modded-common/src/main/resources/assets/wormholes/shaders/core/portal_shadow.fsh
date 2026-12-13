#version 330
#extension GL_ARB_separate_shader_objects : require

uniform sampler2D Sampler0;
layout(location = 0) in vec2 texCoord0;
layout(location = 0) out vec4 fragColor;

void main() {
    if (textureLod(Sampler0, texCoord0, 0.0).a < ALPHA_CUTOUT) discard;
    fragColor = vec4(gl_FragCoord.z);
}
