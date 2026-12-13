#version 330
#extension GL_ARB_separate_shader_objects : require

uniform sampler2D Placed;
uniform sampler2D After;
uniform sampler2D Now;

layout(std140) uniform PackSceneDepth {
    vec4 Origin;
};

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

// Texels revealed this frame keep the plane depth. A temporal pass that takes the closest depth of each 3x3 neighbourhood
// reprojects the texel beside them with the plane depth, which moves its history by the texel's gap: how far apart the
// plane and its true depth put it in the previous frame. Easing the true depth in from the plane over KERNEL x gap texels
// keeps the history move that the neighbourhood pick adds under one texel. The kernel extent is not declared anywhere
// Iris exposes, only coded inside the pack's shader, so it is the 3x3 that closest-depth reprojection uses.
const float KERNEL = 1.0;
const ivec2 AXES[4] = ivec2[4](ivec2(1, 0), ivec2(-1, 0), ivec2(0, 1), ivec2(0, -1));

// the mask holds the depth to write, -1 for a texel revealed this frame, -2 where no view was placed, and the texel's gap
bool revealed(ivec2 texel) {
    if (any(lessThan(texel, ivec2(0))) || any(greaterThanEqual(texel, textureSize(Placed, 0)))) {
        return false;
    }
    float placed = texelFetch(Placed, texel, 0).r;
    return placed < -0.5 && placed > -1.5;
}

// texels from start to the nearest revealed texel along direction, within width; revealed texels run as wide as their
// own gap, so doubling steps land in a run that starts within width and halving finds where it starts
float nearest(ivec2 start, ivec2 direction, float width) {
    float found = -1.0;
    float low = 0.0;
    for (float step = 1.0; step <= width; step *= 2.0) {
        if (revealed(start + direction * int(step))) {
            found = step;
            break;
        }
        low = step;
    }
    if (found < 0.0) {
        if (low == floor(width) || !revealed(start + direction * int(width))) {
            return width;
        }
        found = floor(width);
    }
    while (found - low > 1.0) {
        float middle = floor((low + found) * 0.5);
        if (revealed(start + direction * int(middle))) {
            found = middle;
        } else {
            low = middle;
        }
    }
    return found;
}

void main() {
    ivec2 texel = ivec2(gl_FragCoord.xy);
    ivec2 placedTexel = texel - ivec2(Origin.xy);
    if (any(lessThan(placedTexel, ivec2(0))) || any(greaterThanEqual(placedTexel, textureSize(Placed, 0)))) {
        discard;
    }
    float placed = texelFetch(Placed, placedTexel, 0).r;
    if (placed < 0.0) {
        discard;
    }
    // Now and After are copies of the same depth texture in its own format, so a texel nothing drew at since the placement
    // compares equal bit for bit
    if (texelFetch(Now, texel, 0).r != texelFetch(After, placedTexel, 0).r) {
        discard;
    }
    float width = KERNEL * texelFetch(Placed, placedTexel, 0).g;
    if (width <= 1.0) {
        gl_FragDepth = placed;
    } else {
        // along the axes: a revealed run met at an angle is found at most a factor of the square root of two further out
        float distance = width;
        for (int i = 0; i < 4; i++) {
            distance = min(distance, nearest(placedTexel, AXES[i], width));
        }
        gl_FragDepth = mix(texelFetch(After, placedTexel, 0).r, placed, distance / width);
    }
    fragColor = vec4(0.0);
}
