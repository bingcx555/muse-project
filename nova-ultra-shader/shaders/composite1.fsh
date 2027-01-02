#version 330 compatibility
#include "/lib/common.glsl"

uniform sampler2D colortex0;

in vec2 texcoord;

/* RENDERTARGETS: 3 */
layout(location = 0) out vec4 outBloom;

vec3 brightPass(vec3 c) {
    float l = luminance(c);
    float knee = smoothstep(0.72, 1.65, l);
    return c * knee;
}

void main() {
#if BLOOM == 1
    vec2 texel = 1.0 / vec2(viewWidth, viewHeight);
    vec3 bloom = brightPass(texture(colortex0, texcoord).rgb) * 0.22;
    float totalWeight = 0.22;
    // Multi-radius poisson gather: a cheap stand-in for a mip-chain bloom
    // with a wide, soft falloff and no visible box artifacts.
    float rot = hash12(gl_FragCoord.xy) * 6.28318;
    mat2 rotM = mat2(cos(rot), -sin(rot), sin(rot), cos(rot));
    for (int ring = 0; ring < 4; ring++) {
        float radius = pow(2.6, float(ring)) * 2.2;
        float weight = 1.0 / (1.0 + float(ring) * 0.85);
        for (int i = 0; i < 8; i++) {
            float angle = float(i) / 8.0 * 6.28318;
            vec2 offset = rotM * vec2(cos(angle), sin(angle)) * radius * texel;
            bloom += brightPass(texture(colortex0, texcoord + offset).rgb) * weight;
            totalWeight += weight;
        }
    }
    bloom /= totalWeight;
    outBloom = vec4(bloom * BLOOM_STRENGTH, 1.0);
#else
    outBloom = vec4(0.0, 0.0, 0.0, 1.0);
#endif
}
