#version 330 compatibility
#include "/lib/common.glsl"

uniform sampler2D gtexture;
uniform sampler2D normals;
uniform sampler2D specular;
uniform float alphaTestRef;

in vec2 texcoord;
in vec2 lmcoord;
in vec4 glcolor;
in vec3 normalW;
in vec4 tangentW;
in vec3 worldPos;
in vec2 midTexCoord;
in vec2 tileHalfSize;
in float entityId;
in vec2 screenPos;

/* RENDERTARGETS: 0,1,2 */
layout(location = 0) out vec4 outColor;
layout(location = 1) out vec4 outNormal;
layout(location = 2) out vec4 outAlbedo;

// Parallax occlusion mapping inside the current atlas sprite.
// LabPBR stores height in the normal map's alpha channel; without a PBR
// resource pack alpha is 1 everywhere and this is a no-op.
vec2 parallaxUV(vec2 uv, vec3 viewDirW, vec3 T, vec3 B, vec3 N) {
#if POM == 1
    if (length(worldPos) > 48.0) return uv;
    vec3 viewTS = normalize(vec3(dot(viewDirW, T), dot(viewDirW, B), dot(viewDirW, N)));
    if (viewTS.z < 0.12) return uv;
    vec2 local = (uv - midTexCoord) / tileHalfSize * 0.5 + 0.5;
    int steps = 14;
    float layerDepth = 1.0 / float(steps);
    vec2 delta = viewTS.xy / viewTS.z * 0.055 / float(steps);
    vec2 cur = local;
    float curLayer = 0.0;
    float height = 1.0 - texture(normals, uv).a;
    for (int i = 0; i < 14; i++) {
        if (curLayer >= height) break;
        cur -= delta;
        vec2 atlasUV = midTexCoord + (fract(cur) - 0.5) * 2.0 * tileHalfSize;
        height = 1.0 - texture(normals, atlasUV).a;
        curLayer += layerDepth;
    }
    return midTexCoord + (fract(cur) - 0.5) * 2.0 * tileHalfSize;
#else
    return uv;
#endif
}

void main() {
    vec3 N = normalize(normalW);
    vec3 T = normalize(tangentW.xyz - N * dot(N, tangentW.xyz));
    vec3 B = cross(N, T) * tangentW.w;
    vec3 V = normalize(-worldPos);

    vec2 uv = parallaxUV(texcoord, V, T, B, N);

    vec4 albedoTex = texture(gtexture, uv);
    vec4 color = albedoTex * glcolor;
    if (color.a < alphaTestRef) discard;

    // LabPBR normal map.
    vec4 normalTex = texture(normals, uv);
    vec3 normalTS = normalTex.rgb * 2.0 - 1.0;
    // Some packs store only XY; rebuild Z when it looks empty.
    if (abs(normalTS.z) < 0.01) {
        normalTS.z = sqrt(max(1.0 - dot(normalTS.xy, normalTS.xy), 0.0));
    }
    vec3 mappedN = normalize(T * normalTS.x + B * normalTS.y + N * normalTS.z);
    // Fade normal detail with distance to avoid shimmer.
    float detailFade = exp(-length(worldPos) * 0.012);
    mappedN = normalize(mix(N, mappedN, 0.25 + 0.75 * detailFade));

    // LabPBR specular map: R smoothness, G metalness/F0, B porosity, A emissive.
    vec4 specTex = texture(specular, uv);
    float roughness = 1.0 - specTex.r;
    float metalness = step(0.9, specTex.g) * saturate((specTex.g - 0.9) * 10.0);
    float emissive = specTex.a;

    // Sensible defaults when no PBR resource pack is installed.
    float id = entityId;
    float sss = 0.0;
    bool hasPBR = specTex.r > 0.004 || specTex.g > 0.004 || specTex.a > 0.004;
    if (!hasPBR) {
        roughness = 0.92;
        metalness = 0.0;
        if (id > 99.5 && id < 101.5) { roughness = 0.95; sss = 0.65; }        // leaves/plants
        else if (id > 102.5 && id < 103.5) { emissive = 1.6; roughness = 0.6; } // emissive blocks
        else if (id > 103.5 && id < 104.5) { roughness = 0.32; metalness = 0.9; } // metal blocks
        else if (id > 105.5 && id < 106.5) { emissive = 2.6; roughness = 0.45; } // lava
        else if (id > 106.5 && id < 107.5) { roughness = 0.55; }               // sand/snow/quartz
        else if (id > 107.5 && id < 108.5) { roughness = 0.85; }               // wood
        else if (id > 109.5 && id < 110.5) { emissive = 0.9; }                 // redstone-ish
    } else {
        if (id > 99.5 && id < 101.5) sss = 0.65;
        emissive *= 1.8;
    }
    // Snow/sand sparkle glints.
    if (id > 106.5 && id < 107.5) {
        vec3 cell = floor((worldPos + cameraPosition) * 14.0);
        float glint = step(0.997, hash13(cell)) * saturate(dot(mappedN, sunDirWorld()));
        emissive += glint * 0.6 * dayFactorOf(sunDirWorld());
    }

    Surface s;
    s.albedo = toLinear(color.rgb);
    s.normal = mappedN;
    s.roughness = clamp(roughness, 0.03, 1.0);
    s.metalness = saturate(metalness);
    s.emissive = emissive;
    s.sss = sss;

    vec3 lit = shadeSurface(s, worldPos, lmcoord);
    outColor = vec4(lit, 1.0);
    outNormal = vec4(mappedN * 0.5 + 0.5, s.roughness);
    outAlbedo = vec4(s.albedo, s.metalness);
}
