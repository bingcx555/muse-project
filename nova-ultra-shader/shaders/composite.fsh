#version 330 compatibility
#include "/lib/common.glsl"

uniform sampler2D colortex0;
uniform sampler2D colortex1;
uniform sampler2D colortex2;
uniform sampler2D depthtex0;

in vec2 texcoord;

/* RENDERTARGETS: 0 */
layout(location = 0) out vec4 outColor;

vec3 viewPosFromDepth(vec2 uv, float depth) {
    vec4 ndc = vec4(uv * 2.0 - 1.0, depth * 2.0 - 1.0, 1.0);
    vec4 view = gbufferProjectionInverse * ndc;
    return view.xyz / view.w;
}

float henyeyGreenstein(float cosTheta, float g) {
    float g2 = g * g;
    return (1.0 - g2) / pow(max(1.0 + g2 - 2.0 * g * cosTheta, 1e-4), 1.5) * 0.0796;
}

// Single-tap shadow lookup for volumetric marching.
float shadowPoint(vec3 worldPos) {
    vec4 clip = shadowProjection * shadowModelView * vec4(worldPos, 1.0);
    vec3 ndc = clip.xyz / clip.w;
    vec2 uv = distortShadow(ndc.xy) * 0.5 + 0.5;
    float depth = ndc.z * 0.5 + 0.5;
    if (uv.x < 0.0 || uv.x > 1.0 || uv.y < 0.0 || uv.y > 1.0 || depth > 1.0) return 1.0;
    return step(depth - 0.0006, texture(shadowtex1, uv).r);
}

// ---- Screen-space reflections --------------------------------------------
vec3 screenSpaceReflection(vec3 scene, vec3 viewPos, vec3 normalW, float roughness) {
#if SSR == 1
    if (roughness > 0.38) return scene;
    vec3 normalV = normalize(mat3(gbufferModelView) * normalW);
    vec3 viewDir = normalize(viewPos);
    vec3 rayDir = reflect(viewDir, normalV);
    if (rayDir.z > 0.25) return scene; // ray coming back at the camera
    vec3 rayPos = viewPos + normalV * 0.06;
    float stepLen = 0.22;
    vec2 hitUV = vec2(-1.0);
    for (int i = 0; i < 30; i++) {
        rayPos += rayDir * stepLen;
        stepLen *= 1.16;
        if (rayPos.z > -near) break;
        vec4 clip = gbufferProjection * vec4(rayPos, 1.0);
        vec2 uv = clip.xy / clip.w * 0.5 + 0.5;
        if (uv.x < 0.0 || uv.x > 1.0 || uv.y < 0.0 || uv.y > 1.0) break;
        float sceneDepth = texture(depthtex0, uv).r;
        if (sceneDepth >= 0.9999) continue;
        vec3 hitPos = viewPosFromDepth(uv, sceneDepth);
        float thickness = (-rayPos.z) - (-hitPos.z);
        if (thickness > 0.02 && thickness < 1.4 + stepLen) {
            hitUV = uv;
            break;
        }
    }
    if (hitUV.x < 0.0) return scene;
    vec3 reflected = texture(colortex0, hitUV).rgb;
    float edgeFade = smoothstep(0.0, 0.08, hitUV.x) * smoothstep(1.0, 0.92, hitUV.x)
                   * smoothstep(0.0, 0.08, hitUV.y) * smoothstep(1.0, 0.92, hitUV.y);
    float fresnel = 0.04 + 0.96 * pow(1.0 - saturate(dot(normalW, -normalize(mat3(gbufferModelViewInverse) * viewPos))), 5.0);
    vec4 albedoMetal = texture(colortex2, texcoord);
    vec3 tint = mix(vec3(1.0), albedoMetal.rgb * 2.2, albedoMetal.a);
    float strength = saturate(fresnel * 2.4) * pow(1.0 - roughness, 1.6)
                   * edgeFade * REFLECTION_STRENGTH;
    return mix(scene, reflected * tint, clamp(strength, 0.0, 0.88));
#else
    return scene;
#endif
}

// ---- Volumetric clouds ----------------------------------------------------
float cloudDensity(vec3 absPos, float height01) {
    vec2 wind = vec2(frameTimeCounter * 0.0016, frameTimeCounter * 0.0007);
    vec3 p = vec3(absPos.x * 0.0016 + wind.x * 22.0,
                   absPos.y * 0.0055,
                   absPos.z * 0.0016 + wind.y * 22.0);
    float base = fbm3(p * 2.1);
    float shape = fbm2(absPos.xz * 0.00055 + wind * 7.0);
    float coverage = CLOUD_COVERAGE + rainStrength * 0.30;
    float threshold = mix(0.64, 0.28, saturate(coverage));
    float density = smoothstep(threshold, threshold + 0.30, base * 0.72 + shape * 0.42);
    float heightFade = smoothstep(0.0, 0.22, height01) * smoothstep(1.0, 0.55, height01);
#if CLOUD_QUALITY >= 3
    float erosion = fbm3(p * 7.5 + 13.1);
    density = saturate(density - erosion * 0.22 * (1.0 - density));
#endif
    return density * heightFade;
}

vec3 volumetricClouds(vec3 scene, vec3 dirW, float sceneDist) {
    float cloudBottom = 148.0;
    float cloudTop = 222.0;
    float camY = cameraPosition.y;
    float tEnter, tExit;
    if (abs(dirW.y) < 1e-4) return scene;
    float tBottom = (cloudBottom - camY) / dirW.y;
    float tTop = (cloudTop - camY) / dirW.y;
    tEnter = min(tBottom, tTop);
    tExit = max(tBottom, tTop);
    tEnter = max(tEnter, 0.0);
    tExit = min(tExit, min(sceneDist, 2600.0));
    if (tExit <= tEnter) return scene;

    int steps = 18;
#if CLOUD_QUALITY == 2
    steps = 30;
#elif CLOUD_QUALITY >= 3
    steps = 46;
#endif
    float stepLen = (tExit - tEnter) / float(steps);
    float jitter = hash12(gl_FragCoord.xy + fract(frameTimeCounter) * 17.0);
    float t = tEnter + stepLen * jitter;

    vec3 sunDir = sunDirWorld();
    float day = dayFactorOf(sunDir);
    vec3 sunCol = sunLightColor(sunDir);
    vec3 ambient = mix(atmosphereColor(vec3(0.0, -1.0, 0.0)),
                       atmosphereColor(vec3(0.0, 1.0, 0.0)), 0.65);
    float phase = henyeyGreenstein(dot(dirW, sunDir), 0.62) * 6.0
                + henyeyGreenstein(dot(dirW, sunDir), -0.25) * 1.2;

    vec3 accum = vec3(0.0);
    float transmittance = 1.0;
    for (int i = 0; i < 46; i++) {
        if (i >= steps || transmittance < 0.02) break;
        vec3 pos = dirW * t;
        vec3 absPos = pos + cameraPosition;
        float height01 = saturate((absPos.y - cloudBottom) / (cloudTop - cloudBottom));
        float density = cloudDensity(absPos, height01);
        if (density > 0.003) {
            float powder = 1.0 - exp(-density * 3.2);
            vec3 light = ambient * (0.55 + 0.45 * height01)
                       + sunCol * (0.16 + phase * 0.55) * powder
                       + moonLightColor(moonDirWorld()) * 0.7;
            light *= 1.0 - rainStrength * 0.52;
            float alpha = 1.0 - exp(-density * stepLen * 0.052);
            accum += transmittance * alpha * light;
            transmittance *= 1.0 - alpha;
        }
        t += stepLen;
    }
    vec3 cloudCol = accum / max(1.0 - transmittance, 1e-4);
    // Aerial fade toward the horizon colour.
    float horizonFade = exp(-tEnter * 0.00045);
    cloudCol = mix(atmosphereColor(dirW), cloudCol, horizonFade);
    return mix(scene, cloudCol, 1.0 - transmittance);
}

// Soft 2D cloud fallback when volumetric clouds are off.
vec3 flatClouds(vec3 scene, vec3 dirW, float sceneDist) {
    if (dirW.y < 0.02 || sceneDist < 900.0) return scene;
    vec2 p = dirW.xz / (dirW.y + 0.18) * 1.35
           + vec2(frameTimeCounter * 0.004, frameTimeCounter * 0.0018);
    float cover = fbm2(p * 1.7);
    float alpha = smoothstep(1.0 - CLOUD_COVERAGE, 1.08 - CLOUD_COVERAGE, cover)
                * smoothstep(0.02, 0.16, dirW.y) * 0.82;
    vec3 sunDir = sunDirWorld();
    vec3 col = mix(atmosphereColor(vec3(0.0, -1.0, 0.0)) * 1.2,
                   vec3(1.0, 0.98, 0.96) * (0.12 + dayFactorOf(sunDir) * 1.05),
                   cover);
    col += sunLightColor(sunDir) * pow(saturate(dot(dirW, sunDir)), 8.0) * 0.25;
    return mix(scene, col, alpha);
}

// ---- Volumetric fog + light shafts ---------------------------------------
vec3 volumetricFog(vec3 scene, vec3 dirW, float sceneDist) {
#if VOLUMETRIC_LIGHT == 1
    float marchDist = min(sceneDist, 280.0);
    int steps = 12;
#if VOLUMETRIC_QUALITY == 2
    steps = 20;
#elif VOLUMETRIC_QUALITY >= 3
    steps = 30;
#endif
    float stepLen = marchDist / float(steps);
    float jitter = hash12(gl_FragCoord.xy * 1.37 + fract(frameTimeCounter) * 29.0);
    vec3 sunDir = sunDirWorld();
    float phase = henyeyGreenstein(dot(dirW, sunDir), 0.55) * 5.2
                + henyeyGreenstein(dot(dirW, sunDir), -0.15);
    vec3 sunCol = sunLightColor(sunDir) * GODRAY_STRENGTH;
    vec3 ambient = atmosphereColor(dirW) * 0.85;
    vec3 accum = vec3(0.0);
    float transmittance = 1.0;
    float t = stepLen * (0.35 + jitter * 0.65);
    for (int i = 0; i < 30; i++) {
        if (i >= steps || transmittance < 0.03) break;
        vec3 pos = dirW * t;
        float worldY = pos.y + cameraPosition.y;
        float heightFog = exp(-max(worldY - 62.0, 0.0) * 0.014);
        float density = (0.0026 * heightFog + 0.00055) * FOG_DENSITY
                      * (1.0 + rainStrength * 3.2);
        float shadow = shadowPoint(pos);
        vec3 inscatter = ambient * 0.55
                       + sunCol * phase * shadow * 0.42
                       + moonLightColor(moonDirWorld()) * 0.5 * shadow;
        float alpha = 1.0 - exp(-density * stepLen);
        accum += transmittance * alpha * inscatter;
        transmittance *= 1.0 - alpha;
        t += stepLen;
    }
    return scene * transmittance + accum;
#else
    float fogFactor = 1.0 - exp(-sceneDist * 0.0016 * FOG_DENSITY * (1.0 + rainStrength * 2.4));
    return mix(scene, atmosphereColor(dirW), saturate(fogFactor));
#endif
}

void main() {
    vec3 scene = texture(colortex0, texcoord).rgb;
    float depth = texture(depthtex0, texcoord).r;
    bool isSky = depth >= 0.9999;
    vec3 viewPos = viewPosFromDepth(texcoord, depth);
    vec3 worldPos = mat3(gbufferModelViewInverse) * viewPos;
    vec3 dirW = normalize(worldPos);
    float sceneDist = isSky ? 4000.0 : length(viewPos);

    if (isEyeInWater == 1) {
        // Underwater: absorption fog, caustics, surface light shafts.
        vec3 sunDir = sunDirWorld();
        float day = dayFactorOf(sunDir);
        vec3 waterFog = mix(vec3(0.002, 0.012, 0.030), vec3(0.015, 0.16, 0.24), day);
        waterFog *= 0.55 + 0.45 * saturate(dot(dirW, sunDir) * 0.5 + 0.5);
        float fogF = 1.0 - exp(-sceneDist * 0.048);
        scene = mix(scene, waterFog, saturate(fogF));
#if CAUSTICS == 1
        if (!isSky) {
            vec3 absPos = worldPos + cameraPosition;
            float caust = causticPattern(absPos.xz * 0.8, frameTimeCounter * 0.6);
            scene += vec3(0.65, 0.85, 1.0) * caust * exp(-sceneDist * 0.07) * day * 0.5;
        }
#endif
        float shaft = pow(saturate(dot(dirW, sunDir)), 6.0)
                    * (0.6 + 0.4 * valueNoise2(dirW.xz * 6.0 + frameTimeCounter * 0.4));
        scene += sunLightColor(sunDir) * shaft * 0.16;
        outColor = vec4(scene, 1.0);
        return;
    }
    if (isEyeInWater == 2) {
        float fogF = 1.0 - exp(-sceneDist * 0.55);
        scene = mix(scene * vec3(1.0, 0.45, 0.12), vec3(0.85, 0.22, 0.015) * 1.6, saturate(fogF));
        outColor = vec4(scene, 1.0);
        return;
    }
    if (isEyeInWater == 3) {
        float fogF = 1.0 - exp(-sceneDist * 0.35);
        scene = mix(scene, vec3(0.75, 0.82, 0.95), saturate(fogF));
        outColor = vec4(scene, 1.0);
        return;
    }

    if (!isSky) {
        vec4 normalData = texture(colortex1, texcoord);
        vec3 normalW = normalize(normalData.xyz * 2.0 - 1.0);
        scene = screenSpaceReflection(scene, viewPos, normalW, normalData.w);
    }

#if VOLUMETRIC_CLOUDS == 1
    scene = volumetricClouds(scene, dirW, sceneDist);
#else
    scene = flatClouds(scene, dirW, sceneDist);
#endif

    scene = volumetricFog(scene, dirW, sceneDist);

    // Long-range aerial perspective beyond the volumetric march.
    if (!isSky && sceneDist > 280.0) {
        float f = 1.0 - exp(-(sceneDist - 280.0) * 0.0011 * FOG_DENSITY
                            * (1.0 + rainStrength * 2.0));
        scene = mix(scene, atmosphereColor(dirW), saturate(f));
    }

    outColor = vec4(scene, 1.0);
}
