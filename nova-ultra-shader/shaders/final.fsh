#version 330 compatibility
#include "/lib/common.glsl"

uniform sampler2D colortex0;

in vec2 texcoord;

layout(location = 0) out vec4 outColor;

// ACES filmic approximation (Stephen Hill fit).
vec3 acesTonemap(vec3 x) {
    mat3 m1 = mat3(0.59719, 0.07600, 0.02840,
                   0.35458, 0.90834, 0.13383,
                   0.04823, 0.01566, 0.83777);
    mat3 m2 = mat3(1.60475, -0.10208, -0.00327,
                   -0.53108, 1.10813, -0.07276,
                   -0.07367, -0.00605, 1.07602);
    vec3 v = m1 * x;
    vec3 a = v * (v + 0.0245786) - 0.000090537;
    vec3 b = v * (0.983729 * v + 0.4329510) + 0.238081;
    return saturate(m2 * (a / b));
}

vec3 lensFlare(vec2 uv) {
#if LENS_FLARE == 1
    vec4 sunClip = gbufferProjection * vec4(sunPosition, 1.0);
    if (sunClip.w <= 0.0) return vec3(0.0);
    vec2 sunUV = sunClip.xy / sunClip.w * 0.5 + 0.5;
    if (sunUV.x < -0.35 || sunUV.x > 1.35 || sunUV.y < -0.35 || sunUV.y > 1.35) {
        return vec3(0.0);
    }
    float day = dayFactorOf(sunDirWorld()) * (1.0 - rainStrength);
    if (day <= 0.01) return vec3(0.0);
    vec2 aspect = vec2(aspectRatio, 1.0);
    vec3 flare = vec3(0.0);
    // Ghosts along the sun-to-centre axis.
    for (int i = 1; i <= 4; i++) {
        vec2 ghostPos = mix(sunUV, vec2(0.5), float(i) * 0.34);
        float d = length((uv - ghostPos) * aspect);
        float size = 0.045 + float(i) * 0.028;
        vec3 tint = 0.5 + 0.5 * cos(6.28318 * (float(i) * 0.21 + vec3(0.0, 0.33, 0.67)));
        flare += tint * exp(-d * d / (size * size)) * 0.045;
    }
    // Halo ring.
    float haloDist = length((uv - sunUV) * aspect);
    flare += vec3(1.0, 0.72, 0.45) * exp(-pow(haloDist - 0.34, 2.0) * 90.0) * 0.05;
    // Anamorphic streak.
    flare += vec3(0.45, 0.62, 1.0)
           * exp(-abs(uv.y - sunUV.y) * 160.0)
           * exp(-abs(uv.x - sunUV.x) * 3.2) * 0.10;
    return flare * day;
#else
    return vec3(0.0);
#endif
}

void main() {
    vec2 uv = texcoord;
    vec2 texel = 1.0 / vec2(viewWidth, viewHeight);
    vec3 color;

#if CHROMATIC_ABERRATION == 1
    vec2 centred = uv - 0.5;
    float caAmount = dot(centred, centred) * 0.010;
    color.r = texture(colortex0, uv + centred * caAmount).r;
    color.g = texture(colortex0, uv).g;
    color.b = texture(colortex0, uv - centred * caAmount).b;
#else
    color = texture(colortex0, uv).rgb;
#endif

#if FXAA == 1
    {
        // Lightweight FXAA-style edge smoothing on luminance.
        float lC = luminance(color);
        float lN = luminance(texture(colortex0, uv + vec2(0.0, texel.y)).rgb);
        float lS = luminance(texture(colortex0, uv - vec2(0.0, texel.y)).rgb);
        float lE = luminance(texture(colortex0, uv + vec2(texel.x, 0.0)).rgb);
        float lW = luminance(texture(colortex0, uv - vec2(texel.x, 0.0)).rgb);
        float range = max(max(lN, lS), max(lE, lW)) - min(min(lN, lS), min(lE, lW));
        float edge = smoothstep(0.06, 0.42, range / max(lC, 0.08));
        if (edge > 0.01) {
            vec3 blur = (texture(colortex0, uv + texel).rgb
                       + texture(colortex0, uv - texel).rgb
                       + texture(colortex0, uv + vec2(texel.x, -texel.y)).rgb
                       + texture(colortex0, uv + vec2(-texel.x, texel.y)).rgb) * 0.25;
            color = mix(color, blur, edge * 0.42);
        }
        // Gentle contrast-adaptive sharpening to recover detail.
        vec3 neighbours = (texture(colortex0, uv + vec2(texel.x, 0.0)).rgb
                         + texture(colortex0, uv - vec2(texel.x, 0.0)).rgb
                         + texture(colortex0, uv + vec2(0.0, texel.y)).rgb
                         + texture(colortex0, uv - vec2(0.0, texel.y)).rgb) * 0.25;
        color += (color - neighbours) * 0.28;
    }
#endif

    color += lensFlare(uv);

    // Exposure + filmic tonemap.
    color = acesTonemap(max(color, vec3(0.0)) * EXPOSURE);

    // Vibrance-aware saturation and a soft S-curve.
    float luma = luminance(color);
    float vibrance = SATURATION * (1.0 + (1.0 - saturate(luma)) * 0.18);
    color = mix(vec3(luma), color, vibrance);
    color = mix(color, color * color * (3.0 - 2.0 * color), 0.16);

    // Subtle warm-day / cool-night split tone.
    float day = dayFactorOf(sunDirWorld());
    color *= mix(vec3(0.96, 0.99, 1.08), vec3(1.04, 1.0, 0.95), day);

    // Vignette.
    vec2 vig = uv * (1.0 - uv.yx);
    float vignette = pow(vig.x * vig.y * 18.0, 0.16);
    color *= mix(0.78, 1.0, saturate(vignette));

#if FILM_GRAIN == 1
    float grain = hash12(gl_FragCoord.xy + fract(frameTimeCounter) * 371.0) - 0.5;
    color += grain * 0.028 * (1.0 - luminance(color) * 0.6);
#endif

    // Ordered dither against colour banding in sky/fog gradients.
    float dither = (hash12(gl_FragCoord.xy) - 0.5) / 255.0;
    color = saturate(color + dither);

    outColor = vec4(toSRGB(color), 1.0);
}
