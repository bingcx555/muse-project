// Shared fragment-shader state: uniforms, atmosphere, shadows, PBR lighting.
#include "/lib/util.glsl"

uniform mat4 gbufferModelView;
uniform mat4 gbufferModelViewInverse;
uniform mat4 gbufferProjection;
uniform mat4 gbufferProjectionInverse;
uniform mat4 shadowModelView;
uniform mat4 shadowProjection;
uniform vec3 sunPosition;
uniform vec3 moonPosition;
uniform vec3 shadowLightPosition;
uniform vec3 upPosition;
uniform vec3 cameraPosition;
uniform vec3 fogColor;
uniform vec3 skyColor;
uniform float frameTimeCounter;
uniform float rainStrength;
uniform float wetness;
uniform float sunAngle;
uniform float viewWidth;
uniform float viewHeight;
uniform float aspectRatio;
uniform float near;
uniform float far;
uniform float eyeAltitude;
uniform float nightVision;
uniform float blindness;
uniform int worldTime;
uniform int moonPhase;
uniform int isEyeInWater;
uniform int heldItemId;
uniform int heldBlockLightValue;
uniform int heldBlockLightValue2;
uniform sampler2D shadowtex0;
uniform sampler2D shadowtex1;
uniform sampler2D shadowcolor0;

vec3 sunDirWorld()   { return normalize(mat3(gbufferModelViewInverse) * sunPosition); }
vec3 moonDirWorld()  { return normalize(mat3(gbufferModelViewInverse) * moonPosition); }
vec3 lightDirWorld() { return normalize(mat3(gbufferModelViewInverse) * shadowLightPosition); }

float dayFactorOf(vec3 sunDir) {
    return smoothstep(-0.14, 0.16, sunDir.y);
}
float sunsetFactorOf(vec3 sunDir) {
    return pow(saturate(1.0 - abs(sunDir.y) * 2.6), 2.0) * step(-0.18, sunDir.y);
}

vec3 sunLightColor(vec3 sunDir) {
    float day = dayFactorOf(sunDir);
    float sunset = sunsetFactorOf(sunDir);
    vec3 noon = vec3(1.0, 0.96, 0.90) * 3.1;
    vec3 dusk = vec3(1.0, 0.42, 0.16) * 2.2;
    vec3 col = mix(noon, dusk, sunset);
    return col * day * (1.0 - rainStrength * 0.72);
}
vec3 moonLightColor(vec3 moonDir) {
    float up = smoothstep(-0.05, 0.25, moonDir.y);
    float phase = 1.0 - abs(float(moonPhase) - 0.0) / 7.0 * 0.45;
    return vec3(0.45, 0.58, 0.85) * 0.34 * up * phase * (1.0 - rainStrength * 0.8);
}

// Physically-flavoured gradient atmosphere (not a full scattering integral,
// but with Rayleigh-ish zenith, Mie-ish horizon glow and weather blending).
vec3 atmosphereColor(vec3 dir) {
    vec3 sunDir = sunDirWorld();
    float day = dayFactorOf(sunDir);
    float sunset = sunsetFactorOf(sunDir);
    float h = saturate(dir.y);
    float horizon = pow(1.0 - h, 3.0);

    vec3 zenithDay = vec3(0.10, 0.28, 0.72);
    vec3 horizonDay = vec3(0.62, 0.76, 0.94);
    vec3 zenithNight = vec3(0.004, 0.008, 0.028);
    vec3 horizonNight = vec3(0.020, 0.032, 0.070);
    vec3 zenith = mix(zenithNight, zenithDay, day);
    vec3 horizonCol = mix(horizonNight, horizonDay, day);

    // Sunset paints the horizon around the sun azimuth.
    vec2 dirXZ = normalize(dir.xz + vec2(1e-5));
    vec2 sunXZ = normalize(sunDir.xz + vec2(1e-5));
    float azimuth = pow(saturate(dot(dirXZ, sunXZ) * 0.5 + 0.5), 3.0);
    horizonCol = mix(horizonCol, vec3(1.0, 0.38, 0.14), sunset * azimuth * 0.85);
    zenith = mix(zenith, vec3(0.16, 0.16, 0.42), sunset * 0.45);

    vec3 col = mix(horizonCol, zenith, pow(h, 0.55));

    // Forward-scattering glow around sun and moon.
    float sunDot = saturate(dot(dir, sunDir));
    col += sunLightColor(sunDir) * (pow(sunDot, 350.0) * 0.55 + pow(sunDot, 24.0) * 0.10 + pow(sunDot, 4.0) * 0.045);
    float moonDot = saturate(dot(dir, moonDirWorld()));
    col += vec3(0.5, 0.62, 0.9) * pow(moonDot, 180.0) * 0.10 * (1.0 - day);

    // Below-horizon fade into fog colour so the void is not a hard edge.
    col = mix(col, toLinear(fogColor) * (0.25 + 0.75 * day), smoothstep(0.02, -0.25, dir.y) * 0.8);

    // Weather: grey, desaturated sky.
    vec3 grey = vec3(luminance(col)) * vec3(0.92, 0.97, 1.05) + vec3(0.03, 0.035, 0.045) * day;
    col = mix(col, grey, rainStrength * 0.82);
    return col;
}

float starField(vec3 dir, float night) {
    if (dir.y < 0.01 || night <= 0.01) return 0.0;
    vec2 uv = dir.xz / (dir.y + 0.45);
    vec2 grid = uv * 90.0;
    vec2 id = floor(grid);
    vec2 f = fract(grid) - 0.5;
    vec2 rnd = hash22(id);
    vec2 starPos = (rnd - 0.5) * 0.7;
    float d = length(f - starPos);
    float star = smoothstep(0.09, 0.0, d) * step(0.86, rnd.x);
    float twinkle = 0.72 + 0.28 * sin(frameTimeCounter * (1.5 + rnd.y * 3.0) + rnd.x * 40.0);
    float horizonFade = smoothstep(0.01, 0.22, dir.y);
    return star * twinkle * night * horizonFade * (1.0 - rainStrength);
}

vec3 auroraColor(vec3 dir, float night) {
#if AURORA == 1
    if (dir.y < 0.04 || night <= 0.02) return vec3(0.0);
    float azimuth = atan(dir.x, dir.z);
    float bands = fbm2(vec2(azimuth * 2.4 + frameTimeCounter * 0.018,
                            dir.y * 3.2 - frameTimeCounter * 0.030));
    float curtain = smoothstep(0.46, 0.78, bands);
    float vertical = smoothstep(0.04, 0.20, dir.y) * smoothstep(0.85, 0.38, dir.y);
    float rays = 0.65 + 0.35 * valueNoise2(vec2(azimuth * 46.0, frameTimeCounter * 0.12));
    vec3 col = mix(vec3(0.05, 0.95, 0.42), vec3(0.42, 0.18, 0.95),
                   saturate(dir.y * 1.5 + bands * 0.35));
    return col * curtain * vertical * rays * night * (1.0 - rainStrength) * 0.55;
#else
    return vec3(0.0);
#endif
}

vec3 rainbowColor(vec3 dir, vec3 sunDir) {
#if RAINBOW == 1
    float visibility = smoothstep(0.12, 0.55, wetness) * (1.0 - rainStrength)
                     * dayFactorOf(sunDir) * smoothstep(0.0, 0.10, dir.y);
    if (visibility <= 0.003) return vec3(0.0);
    vec3 antisolar = normalize(vec3(-sunDir.x, -abs(sunDir.y) * 0.55, -sunDir.z));
    float ang = acos(clamp(dot(dir, antisolar), -1.0, 1.0));
    float band = (ang - 0.733) / 0.028;              // ~42 degrees, primary bow
    float bow = exp(-band * band);
    float band2 = (ang - 0.895) / 0.034;             // ~51 degrees, secondary bow
    float bow2 = exp(-band2 * band2) * 0.35;
    vec3 spectrum = 0.5 + 0.5 * cos(6.28318 * (band * 0.16 + vec3(0.0, 0.33, 0.67)));
    vec3 spectrum2 = 0.5 + 0.5 * cos(6.28318 * (-band2 * 0.16 + vec3(0.0, 0.33, 0.67)));
    return (spectrum * bow + spectrum2 * bow2) * visibility * 0.34;
#else
    return vec3(0.0);
#endif
}

float shootingStar(vec3 dir, float night) {
#if SHOOTING_STARS == 1
    if (night <= 0.05 || dir.y < 0.12) return 0.0;
    float cycle = frameTimeCounter / 17.0;
    float id = floor(cycle);
    float t = fract(cycle);
    if (t > 0.10 || hash12(vec2(id, 7.0)) < 0.45) return 0.0;
    vec3 start = normalize(vec3(hash12(vec2(id, 1.0)) * 2.0 - 1.0,
                                0.55 + hash12(vec2(id, 2.0)) * 0.4,
                                hash12(vec2(id, 3.0)) * 2.0 - 1.0));
    vec3 vel = normalize(vec3(hash12(vec2(id, 4.0)) - 0.5, -0.45,
                              hash12(vec2(id, 5.0)) - 0.5));
    vec3 head = normalize(start + vel * t * 2.4);
    float d = acos(clamp(dot(dir, head), -1.0, 1.0));
    float fade = sin(t / 0.10 * 3.14159);
    return exp(-d * d * 9000.0) * fade * night * 2.4;
#else
    return 0.0;
#endif
}

// Full sky: atmosphere + sun disc + moon disc/phase + stars + extras.
vec3 skyRadiance(vec3 dir) {
    vec3 sunDir = sunDirWorld();
    vec3 moonDir = moonDirWorld();
    float day = dayFactorOf(sunDir);
    float night = 1.0 - day;
    vec3 col = atmosphereColor(dir);

    // Sun disc with limb darkening and corona.
    float sunCos = dot(dir, sunDir);
    float sunDisc = smoothstep(0.99930, 0.99972, sunCos);
    float limb = saturate((sunCos - 0.99930) / 0.00070);
    col += sunLightColor(sunDir) * sunDisc * (2.2 + 5.0 * limb) * (1.0 - rainStrength * 0.9);
    col += sunLightColor(sunDir) * pow(saturate(sunCos), 900.0) * 0.8;

    // Moon disc with a simple phase terminator and surface noise.
    vec3 mT = normalize(cross(vec3(0.0, 1.0, 0.0), moonDir) + vec3(1e-5));
    vec3 mB = cross(moonDir, mT);
    vec2 muv = vec2(dot(dir, mT), dot(dir, mB)) / 0.043;
    float mr = length(muv);
    float moonDisc = smoothstep(1.0, 0.93, mr);
    if (moonDisc > 0.0) {
        float phaseAngle = float(moonPhase) / 8.0 * 6.28318;
        float lit = smoothstep(-0.35, 0.35, muv.x * cos(phaseAngle) + (1.0 - abs(sin(phaseAngle))) * 0.0
                               + sin(phaseAngle) * 0.55);
        lit = max(lit, 0.055); // earthshine
        float surface = 0.72 + 0.38 * fbm2(muv * 3.4 + 4.7);
        col += vec3(0.82, 0.88, 1.0) * moonDisc * lit * surface * 1.35
             * night * (1.0 - rainStrength * 0.92);
    }

    col += vec3(0.9, 0.94, 1.0) * starField(dir, night) * 1.5;
    // Milky-way band.
    float band = exp(-pow(dot(dir, normalize(vec3(0.62, 0.18, 0.76))), 2.0) * 7.0);
    col += vec3(0.55, 0.62, 0.85) * band * fbm2(dir.xz / (abs(dir.y) + 0.35) * 2.6)
         * night * 0.16 * (1.0 - rainStrength) * smoothstep(0.0, 0.25, dir.y);
    col += auroraColor(dir, night);
    col += rainbowColor(dir, sunDir);
    col += vec3(1.0, 0.97, 0.92) * shootingStar(dir, night);
    return col;
}

// ---- Shadows -------------------------------------------------------------
// Returns coloured light transmission: 1 = fully lit, 0 = fully shadowed,
// tinted when the occluder is translucent (stained glass, water, ice).
vec3 shadowTransmission(vec3 worldPos, vec3 normal) {
    vec3 biased = worldPos + normal * 0.055;
    vec4 shadowClip = shadowProjection * shadowModelView * vec4(biased, 1.0);
    vec3 shadowNDC = shadowClip.xyz / shadowClip.w;
    vec2 distorted = distortShadow(shadowNDC.xy);
    vec2 uv = distorted * 0.5 + 0.5;
    float depth = shadowNDC.z * 0.5 + 0.5;
    if (uv.x < 0.001 || uv.x > 0.999 || uv.y < 0.001 || uv.y > 0.999 || depth > 1.0) {
        return vec3(1.0);
    }
    float radius = float(SHADOW_SOFTNESS) / float(SHADOW_MAP_RESOLUTION)
                 / distortFactor(shadowNDC.xy);
    float bias = 0.00045;
    float litAll = 0.0;
    float litOpaque = 0.0;
    // 12-tap poisson PCF, rotated per-pixel to hide banding.
    float rot = hash12(gl_FragCoord.xy) * 6.28318;
    mat2 rotM = mat2(cos(rot), -sin(rot), sin(rot), cos(rot));
    vec2 taps[12];
    taps[0] = vec2(-0.94, -0.40); taps[1] = vec2(0.94, 0.40);
    taps[2] = vec2(-0.09, -0.99); taps[3] = vec2(0.09, 0.99);
    taps[4] = vec2(-0.99, 0.09);  taps[5] = vec2(0.99, -0.09);
    taps[6] = vec2(-0.55, 0.83);  taps[7] = vec2(0.55, -0.83);
    taps[8] = vec2(-0.83, -0.55); taps[9] = vec2(0.83, 0.55);
    taps[10] = vec2(-0.35, -0.35); taps[11] = vec2(0.35, 0.35);
    for (int i = 0; i < 12; i++) {
        vec2 tapUV = uv + rotM * taps[i] * radius;
        litAll += step(depth - bias, texture(shadowtex0, tapUV).r);
        litOpaque += step(depth - bias, texture(shadowtex1, tapUV).r);
    }
    litAll /= 12.0;
    litOpaque /= 12.0;
    vec4 caster = texture(shadowcolor0, uv);
    vec3 tint = mix(vec3(1.0), saturate(toLinear(caster.rgb) * 2.4),
                    saturate(litOpaque - litAll) * (1.0 - caster.a * 0.35));
    // Fade shadows out at the edge of the shadow camera.
    float distFade = 1.0 - smoothstep(SHADOW_DISTANCE * 0.72, SHADOW_DISTANCE * 0.98,
                                      length(worldPos.xz));
    return mix(vec3(1.0), tint * litOpaque, distFade);
}

// Cheap 2D cloud-shadow projection that roughly matches the volumetric layer.
float cloudShadowFactor(vec3 worldPos, vec3 sunDir) {
#if VOLUMETRIC_CLOUDS == 1
    if (sunDir.y < 0.06) return 1.0;
    vec2 p = (worldPos.xz + cameraPosition.xz) * 0.0016
           + sunDir.xz / max(sunDir.y, 0.18) * 0.55
           + vec2(frameTimeCounter * 0.0016, frameTimeCounter * 0.0007);
    float cover = fbm2(p * 2.2);
    float shadow = smoothstep(CLOUD_COVERAGE + 0.10, CLOUD_COVERAGE + 0.34, cover);
    return 1.0 - shadow * 0.42 * dayFactorOf(sunDir) * (1.0 - rainStrength * 0.5);
#else
    return 1.0;
#endif
}

// ---- PBR surface shading -------------------------------------------------
struct Surface {
    vec3 albedo;      // linear
    vec3 normal;      // world space
    float roughness;
    float metalness;
    float emissive;   // multiplier on albedo
    float sss;        // subsurface wrap amount (leaves, plants, skin-ish)
};

float ggxD(float roughness, float nDotH) {
    float a = roughness * roughness;
    float a2 = a * a;
    float d = nDotH * nDotH * (a2 - 1.0) + 1.0;
    return a2 / max(3.14159 * d * d, 1e-6);
}
float smithG(float roughness, float nDotV, float nDotL) {
    float k = roughness * roughness * 0.5;
    float gv = nDotV / max(nDotV * (1.0 - k) + k, 1e-5);
    float gl = nDotL / max(nDotL * (1.0 - k) + k, 1e-5);
    return gv * gl;
}

vec3 shadeSurface(Surface s, vec3 worldPos, vec2 lm) {
    vec3 N = normalize(s.normal);
    vec3 V = normalize(-worldPos);
    vec3 sunDir = sunDirWorld();
    vec3 moonDir = moonDirWorld();
    float day = dayFactorOf(sunDir);
    float skyExposure = pow(saturate(lm.y), 1.35);

    // Wet surfaces: darker, smoother, more reflective (rain puddles).
#if RAIN_PUDDLES == 1
    float wet = wetness * smoothstep(0.35, 0.85, N.y) * skyExposure;
    s.albedo *= mix(1.0, 0.68, wet);
    s.roughness = mix(s.roughness, 0.08, wet * 0.85);
#endif

    vec3 shadow = shadowTransmission(worldPos, N);
    float cloudShadow = cloudShadowFactor(worldPos, sunDir);

    // Direct sun + moon (GGX specular, wrap diffuse for SSS materials).
    vec3 direct = vec3(0.0);
    {
        vec3 L = sunDir;
        float nDotL = dot(N, L);
        float wrap = saturate((nDotL + s.sss) / (1.0 + s.sss));
        vec3 H = normalize(L + V);
        float nDotH = saturate(dot(N, H));
        float nDotV = saturate(dot(N, V));
        vec3 F0 = mix(vec3(0.04), s.albedo, s.metalness);
        vec3 F = F0 + (1.0 - F0) * pow(1.0 - saturate(dot(H, V)), 5.0);
        vec3 spec = ggxD(s.roughness, nDotH) * smithG(s.roughness, nDotV, saturate(nDotL))
                  * F / max(4.0 * nDotV * saturate(nDotL), 1e-4);
        vec3 diffuse = s.albedo * (1.0 - s.metalness) * wrap / 3.14159;
        direct += (diffuse * 3.14159 + spec * saturate(nDotL))
                * sunLightColor(sunDir) * shadow * cloudShadow * skyExposure;
        // Translucency: light shining through leaves/plants toward camera.
        float through = pow(saturate(dot(V, -L)), 3.0) * s.sss;
        direct += s.albedo * sunLightColor(sunDir) * through * shadow * skyExposure * 0.85;
    }
    {
        vec3 L = moonDir;
        float nDotL = saturate(dot(N, L));
        float wrap = saturate((dot(N, L) + s.sss) / (1.0 + s.sss));
        vec3 H = normalize(L + V);
        vec3 F0 = mix(vec3(0.04), s.albedo, s.metalness);
        vec3 F = F0 + (1.0 - F0) * pow(1.0 - saturate(dot(H, V)), 5.0);
        vec3 spec = ggxD(s.roughness, saturate(dot(N, H)))
                  * smithG(s.roughness, saturate(dot(N, V)), nDotL) * F
                  / max(4.0 * saturate(dot(N, V)) * nDotL, 1e-4);
        direct += (s.albedo * (1.0 - s.metalness) * wrap + spec * nDotL)
                * moonLightColor(moonDir) * shadow * skyExposure;
    }

    // Hemisphere sky ambient + ground bounce.
    vec3 skyAmb = mix(atmosphereColor(vec3(0.0, -1.0, 0.0)) * 0.55,
                      atmosphereColor(vec3(0.0, 1.0, 0.0)),
                      N.y * 0.5 + 0.5);
    vec3 ambient = s.albedo * (1.0 - s.metalness) * skyAmb
                 * (0.16 + 0.84 * skyExposure) * 1.15;
    ambient += s.albedo * vec3(0.010, 0.012, 0.018); // never pitch black

    // Block light (torches, lava, glowstone...) with a gentle flicker.
    float block = pow(saturate(lm.x), 2.1);
    float flicker = 0.94 + 0.06 * valueNoise2(vec2(frameTimeCounter * 2.7, lm.x * 13.0));
    vec3 torchCol = vec3(1.0, 0.52, 0.20);
    vec3 blockLight = s.albedo * torchCol * block * 2.35 * flicker;
    // Specular glint from nearby block light, faked from the light level.
    blockLight += torchCol * block * block * pow(1.0 - s.roughness, 3.0) * 0.35;

    // Dynamic held-item light.
#if DYNAMIC_LIGHTS == 1
    float held = float(max(heldBlockLightValue, heldBlockLightValue2)) / 15.0;
    if (held > 0.01) {
        float dist = length(worldPos);
        float atten = held * held / (1.0 + dist * dist * 0.055);
        vec3 heldCol = (heldItemId == 200) ? vec3(0.25, 0.75, 1.0) : torchCol;
        blockLight += s.albedo * heldCol * atten * 2.6 * flicker;
    }
#endif

    // Environment reflection from the procedural sky.
    vec3 R = reflect(-V, N);
    R.y = abs(R.y) * 0.92 + 0.04;
    float fresnel = pow(1.0 - saturate(dot(N, V)), 5.0);
    vec3 F0 = mix(vec3(0.04), s.albedo, s.metalness);
    vec3 envF = F0 + (max(vec3(1.0 - s.roughness), F0) - F0) * fresnel;
    vec3 env = atmosphereColor(normalize(R)) * envF
             * pow(1.0 - s.roughness, 2.0) * REFLECTION_STRENGTH
             * (0.12 + 0.88 * skyExposure);

    vec3 col = direct + ambient + blockLight + env;
    col += s.albedo * s.emissive * EMISSIVE_STRENGTH;
    col *= 1.0 + nightVision * 1.6;
    col *= 1.0 - blindness * 0.92;
    return col;
}
