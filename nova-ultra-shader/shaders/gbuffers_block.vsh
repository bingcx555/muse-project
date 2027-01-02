#version 330 compatibility
#include "/lib/util.glsl"

in vec3 mc_Entity;
in vec2 mc_midTexCoord;
in vec4 at_tangent;

uniform mat4 gbufferModelView;
uniform mat4 gbufferModelViewInverse;
uniform vec3 cameraPosition;
uniform float frameTimeCounter;
uniform float rainStrength;

out vec2 texcoord;
out vec2 lmcoord;
out vec4 glcolor;
out vec3 normalW;
out vec4 tangentW;
out vec3 worldPos;
out vec2 midTexCoord;
out vec2 tileHalfSize;
out float entityId;
out vec2 screenPos;

void main() {
    texcoord = (gl_TextureMatrix[0] * gl_MultiTexCoord0).xy;
    lmcoord = (gl_TextureMatrix[1] * gl_MultiTexCoord1).xy;
    lmcoord = clamp(lmcoord / (30.0 / 32.0) - (1.0 / 32.0), 0.0, 1.0);
    glcolor = gl_Color;
    midTexCoord = mc_midTexCoord;
    tileHalfSize = max(abs(texcoord - midTexCoord), vec2(1e-6));
    entityId = mc_Entity.x;

    vec3 viewPos = (gl_ModelViewMatrix * gl_Vertex).xyz;
    vec3 playerPos = (gbufferModelViewInverse * vec4(viewPos, 1.0)).xyz;

    normalW = normalize(mat3(gbufferModelViewInverse) * (gl_NormalMatrix * gl_Normal));
    vec3 tangentView = gl_NormalMatrix * at_tangent.xyz;
    tangentW = vec4(normalize(mat3(gbufferModelViewInverse) * tangentView), at_tangent.w);

#if WAVING_FOLIAGE == 1
    float id = mc_Entity.x;
    if (id > 99.5 && id < 101.5) {
        vec3 absPos = playerPos + cameraPosition;
        float wind = 0.55 + rainStrength * 1.5;
        float phase = frameTimeCounter * (1.6 + rainStrength * 1.6)
                    + absPos.x * 0.55 + absPos.z * 0.42 + absPos.y * 0.25;
        float sway = sin(phase) * 0.045 + sin(phase * 2.37 + 1.3) * 0.020;
        float weight = 1.0;
        if (id > 100.5) {
            // Plants/crops: roots stay planted, tips move.
            weight = smoothstep(0.25, 1.0, fract(absPos.y + 0.001));
        }
        playerPos.x += sway * wind * weight;
        playerPos.z += cos(phase * 0.83) * 0.032 * wind * weight;
        playerPos.y += sin(phase * 1.71) * 0.012 * weight;
    }
#endif

    worldPos = playerPos;
    vec4 clip = gl_ProjectionMatrix * gbufferModelView * vec4(playerPos, 1.0);
    gl_Position = clip;
    screenPos = clip.xy / max(clip.w, 1e-6) * 0.5 + 0.5;
}
