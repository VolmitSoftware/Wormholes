#version 330
#extension GL_ARB_separate_shader_objects : require
// Six texels a slot: sky, block, night vision and darkness factors; boss darkening and brightness; block tint; sky light;
// ambient; night vision colour. The same arithmetic as the game's lightmap shader, one 16x16 slot per projection.
#include <wormholes:merged_frame.glsl>
layout(location = 0) out vec4 fragColor;

float get_brightness(float level) {
    return level / (4.0 - 3.0 * level);
}

vec3 notGamma(vec3 color) {
    float maxComponent = max(max(color.x, color.y), color.z);
    float maxInverted = 1.0f - maxComponent;
    float maxScaled = 1.0f - maxInverted * maxInverted * maxInverted * maxInverted;
    return color * (maxScaled / maxComponent);
}

float parabolicMixFactor(float level) {
    return (2.0 * level - 1.0) * (2.0 * level - 1.0);
}

void main() {
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    int base = (pixel.x / 16) * 6;
    vec4 factors = frameLightmapTexel(base);
    vec4 darkening = frameLightmapTexel(base + 1);
    vec3 blockLightTint = frameLightmapTexel(base + 2).rgb;
    vec3 skyLightColor = frameLightmapTexel(base + 3).rgb;
    vec3 ambientColor = frameLightmapTexel(base + 4).rgb;
    vec3 nightVision = frameLightmapTexel(base + 5).rgb;
    float block_level = floor(float(pixel.x % 16)) / 15;
    float sky_level = floor(float(pixel.y)) / 15;

    float block_brightness = get_brightness(block_level) * factors.y;
    float sky_brightness = get_brightness(sky_level) * factors.x;

    vec3 nightVisionColor = nightVision * factors.z;
    vec3 color = max(ambientColor, nightVisionColor);

    color += skyLightColor * sky_brightness;

    vec3 BlockLightColor = mix(blockLightTint, vec3(1.0), 0.9 * parabolicMixFactor(block_level));
    color += BlockLightColor * block_brightness;

    color = mix(color, color * vec3(0.7, 0.6, 0.6), darkening.x);

    color = color - vec3(factors.w);

    color = clamp(color, 0.0, 1.0);
    vec3 notGamma = notGamma(color);
    color = mix(color, notGamma, darkening.y);

    fragColor = vec4(color, 1.0);
}
