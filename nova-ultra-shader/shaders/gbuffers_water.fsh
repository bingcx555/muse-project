#version 330 compatibility
#include "/lib/common.glsl"

uniform sampler2D gtexture;
uniform sampler2D normals;
uniform sampler2D specular;
uniform sampler2D colortex4;
uniform sampler2D depthtex1;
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

float linearDepth(float depth) {
    return (2.0 * near * far) / (far + near - (depth * 2.0 - 1.0) * (far - near));
}

// Analytic sum-of-sines wave normal (cheap, no texture fetches).
vec3 waveNormal(vec2 p, float t, float strength) {
    vec2 grad = vec2(0.0);
    // direction, frequency, speed, amplitude
    grad += vec2(0.80, 0.60) * cos(dot(p, vec2(0.80, 0.60)) * 1.35 + t * 1.45) * 0.055;
    grad += vec2(-0.51, 0.86) * cos(dot(p, vec2(-0.51, 0.86)) * 2.30 + t * 1.90) * 0.038;
    grad += vec2(0.97, -0.24) * cos(dot(p, vec2(0.97, -0.24)) * 4.10 + t * 2.60) * 0.022;
#if WATER_QUALITY >= 2
    grad += vec2(-0.86, -0.51) * cos(dot(p, vec2(-0.86, -0.51)) * 7.30 + t * 3.40) * 0.012;
    grad += vec2(0.31, 0.95) * cos(dot(p, vec2(0.31, 0.95)) * 11.0 + t * 4.30) * 0.007;
#endif
#if WATER_QUALITY >= 3
    float n1 = valueNoise2(p * 2.6 + vec2(t * 0.55, t * 0.34));
    float n2 = valueNoise2(p * 5.2 - vec2(t * 0.42, t * 0.61));
    grad += vec2(n1 - 0.5, n2 - 0.5) * 0.055;
#endif
    return normalize(vec3(-grad.x * strength, 1.0, -grad.y * strength));
}

void main() {
    vec4 tex = texture(gtexture, texcoord);
    vec4 color = tex * glcolor;
    float id = entityId;
    vec3 N = normalize(normalW);
    vec3 V = normalize(-worldPos);
    float dist = length(worldPos);

    bool isWater = id > 101.5 && id < 102.5;
    bool isLava = id > 105.5 && id < 106.5;
    bool isPortal = id > 110.5 && id < 111.5;

    if (isLava) {
        vec2 flowP = (worldPos.xz + cameraPosition.xz) * 0.55
                   + vec2(frameTimeCounter * 0.030, frameTimeCounter * 0.021);
        float crust = fbm2(flowP * 2.2);
        vec3 lavaCol = mix(vec3(0.55, 0.06, 0.005), vec3(1.0, 0.42, 0.05),
                           smoothstep(0.32, 0.72, crust));
        lavaCol = mix(lavaCol, vec3(1.0, 0.85, 0.35), smoothstep(0.72, 0.92, crust));
        outColor = vec4(lavaCol * 2.9 * EMISSIVE_STRENGTH, 1.0);
        outNormal = vec4(N * 0.5 + 0.5, 0.45);
        outAlbedo = vec4(lavaCol, 0.0);
        return;
    }

    if (isPortal) {
        float swirl = fbm2((worldPos.xy + worldPos.zx) * 1.4
                           + vec2(frameTimeCounter * 0.16, -frameTimeCounter * 0.11));
        vec3 portalCol = mix(vec3(0.16, 0.02, 0.38), vec3(0.62, 0.22, 1.0), swirl);
        outColor = vec4(portalCol * 1.9 * EMISSIVE_STRENGTH, 0.88);
        outNormal = vec4(N * 0.5 + 0.5, 0.2);
        outAlbedo = vec4(portalCol, 0.0);
        return;
    }

    if (!isWater) {
        // Glass, ice, slime, honey and other translucent blocks.
        if (color.a < 0.02) discard;
        float roughness = (id > 104.5 && id < 105.5) ? 0.08 : 0.42;
        Surface s;
        s.albedo = toLinear(color.rgb);
        s.normal = N;
        s.roughness = roughness;
        s.metalness = 0.0;
        s.emissive = 0.0;
        s.sss = 0.15;
        vec3 lit = shadeSurface(s, worldPos, lmcoord);
        float fres = pow(1.0 - saturate(dot(N, V)), 5.0);
        float alpha = clamp(color.a + fres * 0.55, 0.0, 1.0);
        outColor = vec4(lit, alpha);
        outNormal = vec4(N * 0.5 + 0.5, roughness);
        outAlbedo = vec4(s.albedo, 0.0);
        return;
    }

    // ---- Water ------------------------------------------------------------
    vec3 absPos = worldPos + cameraPosition;
    vec3 waveN = vec3(0.0, 1.0, 0.0);
#if WATER_WAVES == 1
    float waveStrength = smoothstep(0.25, 0.85, abs(N.y));
    waveN = waveNormal(absPos.xz, frameTimeCounter, 1.0);
    // Blend in a PBR normal map when a resource pack provides one.
    vec3 mapN = texture(normals, texcoord).rgb * 2.0 - 1.0;
    if (length(mapN.xy) > 0.03) {
        vec3 T = normalize(tangentW.xyz - N * dot(N, tangentW.xyz));
        vec3 B = cross(N, T) * tangentW.w;
        vec3 mapped = normalize(T * mapN.x + B * mapN.y + N * max(mapN.z, 0.15));
        waveN = normalize(mix(waveN, mapped, 0.55));
    }
    waveN = normalize(mix(N, waveN, waveStrength));
    // Rain ripples.
    if (rainStrength > 0.02 && N.y > 0.5) {
        vec2 rp = absPos.xz * 3.1;
        float ripple = valueNoise2(rp + frameTimeCounter * 2.2)
                     - valueNoise2(rp * 1.7 - frameTimeCounter * 2.9);
        waveN = normalize(waveN + vec3(ripple, 0.0, -ripple) * 0.10 * rainStrength);
    }
    // Waterfall flow streaks on vertical faces.
    if (abs(N.y) < 0.5) {
        float flow = sin(absPos.y * 6.0 - frameTimeCounter * 7.0
                         + valueNoise2(absPos.xz * 4.0) * 5.0);
        waveN = normalize(waveN + vec3(flow * 0.05, 0.0, flow * 0.05));
    }
#else
    waveN = N;
#endif

    float opaqueDist = linearDepth(texture(depthtex1, screenPos).r);
    float waterDepth = max(opaqueDist - dist, 0.0);

    // Refraction: distort the opaque scene copy behind the surface.
    vec2 refrOffset = waveN.xz * 0.055 / (1.0 + dist * 0.08);
    vec2 refrUV = clamp(screenPos + refrOffset, vec2(0.001), vec2(0.999));
    vec3 refracted = texture(colortex4, refrUV).rgb;

    // Depth absorption: shallow = biome tint, deep = dark blue-green.
    vec3 shallowCol = toLinear(color.rgb) * 1.15;
    vec3 deepCol = shallowCol * vec3(0.10, 0.34, 0.48);
    vec3 absorb = exp(-waterDepth * vec3(0.42, 0.20, 0.13));
    vec3 body = refracted * absorb + deepCol * (1.0 - absorb.g) * 0.55;
    body *= 0.35 + 0.65 * pow(saturate(lmcoord.y), 1.2);
    body += shallowCol * pow(saturate(lmcoord.x), 2.0) * vec3(1.0, 0.55, 0.25) * 0.35;

    // Caustic shimmer in shallow water.
#if CAUSTICS == 1
    float caust = causticPattern(absPos.xz * 0.85, frameTimeCounter * 0.55);
    body += vec3(0.75, 0.92, 1.0) * caust * exp(-waterDepth * 0.55)
          * dayFactorOf(sunDirWorld()) * saturate(lmcoord.y) * 0.55;
#endif

    // Reflection: procedural sky + sun/moon glint (SSR adds scene detail later).
    vec3 R = reflect(-V, waveN);
    R.y = abs(R.y);
    vec3 reflection = atmosphereColor(normalize(R)) * 1.05;
    vec3 sunDir = sunDirWorld();
    vec3 H = normalize(sunDir + V);
    float glint = ggxD(0.07, saturate(dot(waveN, H)))
                * saturate(dot(waveN, sunDir));
    reflection += sunLightColor(sunDir) * glint * 0.55
                * shadowTransmission(worldPos, waveN);
    vec3 moonH = normalize(moonDirWorld() + V);
    reflection += moonLightColor(moonDirWorld())
                * ggxD(0.09, saturate(dot(waveN, moonH))) * 0.5;

    float fresnel = 0.02 + 0.98 * pow(1.0 - saturate(dot(waveN, V)), 5.0);
    fresnel = clamp(fresnel * REFLECTION_STRENGTH, 0.0, 0.96);
    // Looking straight down into shallow water: mostly see-through.
    fresnel *= mix(0.35, 1.0, smoothstep(0.0, 2.2, waterDepth));

    vec3 col = mix(body, reflection, fresnel);

    // Shore foam + crest foam.
    float foamEdge = smoothstep(0.55, 0.05, waterDepth);
    float foamNoise = fbm2(absPos.xz * 2.4 + vec2(frameTimeCounter * 0.35, -frameTimeCounter * 0.27));
    float foam = foamEdge * smoothstep(0.42, 0.72, foamNoise + foamEdge * 0.35);
    foam += smoothstep(0.965, 1.0, waveN.y * -1.0 + 1.0) * 0.0; // reserved
    vec3 foamCol = vec3(0.92, 0.97, 1.0) * (0.25 + 0.75 * dayFactorOf(sunDir));
    col = mix(col, foamCol, saturate(foam) * 0.85);

    // Soft shoreline fade.
    float shoreFade = smoothstep(0.0, 0.35, waterDepth);
    col = mix(refracted, col, max(shoreFade, 0.25));

    outColor = vec4(col, 1.0);
    outNormal = vec4(waveN * 0.5 + 0.5, 0.06);
    outAlbedo = vec4(shallowCol, 0.0);
}
