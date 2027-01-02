#version 330 compatibility
#include "/lib/common.glsl"

uniform sampler2D colortex0;
uniform sampler2D colortex1;
uniform sampler2D depthtex0;

in vec2 texcoord;

/* RENDERTARGETS: 0,4 */
layout(location = 0) out vec4 outColor;
layout(location = 1) out vec4 outOpaqueCopy;

vec3 viewPosFromDepth(vec2 uv, float depth) {
    vec4 ndc = vec4(uv * 2.0 - 1.0, depth * 2.0 - 1.0, 1.0);
    vec4 view = gbufferProjectionInverse * ndc;
    return view.xyz / view.w;
}

void main() {
    vec3 color = texture(colortex0, texcoord).rgb;
    float depth = texture(depthtex0, texcoord).r;

#if SSAO == 1
    if (depth < 0.9999) {
        vec3 viewPos = viewPosFromDepth(texcoord, depth);
        vec3 normalW = normalize(texture(colortex1, texcoord).xyz * 2.0 - 1.0);
        vec3 normalV = normalize(mat3(gbufferModelView) * normalW);
        float dist = length(viewPos);
        if (dist < 72.0) {
            float radius = 0.65;
            float rot = hash12(gl_FragCoord.xy) * 6.28318;
            vec3 tangent = normalize(abs(normalV.y) < 0.9
                ? cross(vec3(0.0, 1.0, 0.0), normalV)
                : cross(vec3(1.0, 0.0, 0.0), normalV));
            vec3 bitangent = cross(normalV, tangent);
            float occlusion = 0.0;
            int samples = 16;
            for (int i = 0; i < 16; i++) {
                float fi = float(i);
                float angle = rot + fi * 2.39996; // golden angle spiral
                float r = radius * sqrt((fi + 0.5) / 16.0);
                vec3 offset = (tangent * cos(angle) + bitangent * sin(angle)) * r
                            + normalV * (radius * 0.55 * hash12(vec2(fi, rot)));
                vec3 samplePos = viewPos + offset;
                vec4 clip = gbufferProjection * vec4(samplePos, 1.0);
                vec2 sampleUV = clip.xy / clip.w * 0.5 + 0.5;
                if (sampleUV.x < 0.0 || sampleUV.x > 1.0 ||
                    sampleUV.y < 0.0 || sampleUV.y > 1.0) continue;
                float sampleDepth = texture(depthtex0, sampleUV).r;
                vec3 occluderPos = viewPosFromDepth(sampleUV, sampleDepth);
                float rangeCheck = smoothstep(0.0, 1.0, radius / max(abs(viewPos.z - occluderPos.z), 1e-4));
                occlusion += (occluderPos.z >= samplePos.z + 0.025 ? 1.0 : 0.0) * rangeCheck;
            }
            float ao = 1.0 - (occlusion / float(samples)) * 0.72;
            ao = mix(1.0, ao, exp(-dist * 0.018));
            color *= ao;
        }
    }
#endif

    outColor = vec4(color, 1.0);
    // Opaque-scene copy for water refraction in the translucent pass.
    outOpaqueCopy = vec4(color, 1.0);
}
