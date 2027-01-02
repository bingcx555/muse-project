#version 330 compatibility
#include "/lib/util.glsl"

in vec3 mc_Entity;

uniform mat4 shadowModelView;
uniform mat4 shadowModelViewInverse;
uniform vec3 cameraPosition;
uniform float frameTimeCounter;
uniform float rainStrength;

out vec2 texcoord;
out vec4 glcolor;
out float entityId;

void main() {
    texcoord = (gl_TextureMatrix[0] * gl_MultiTexCoord0).xy;
    glcolor = gl_Color;
    entityId = mc_Entity.x;

    vec3 shadowViewPos = (gl_ModelViewMatrix * gl_Vertex).xyz;
    vec3 playerPos = (shadowModelViewInverse * vec4(shadowViewPos, 1.0)).xyz;

#if WAVING_FOLIAGE == 1
    float id = mc_Entity.x;
    if (id > 99.5 && id < 101.5) {
        vec3 absPos = playerPos + cameraPosition;
        float wind = 0.55 + rainStrength * 1.5;
        float phase = frameTimeCounter * (1.6 + rainStrength * 1.6)
                    + absPos.x * 0.55 + absPos.z * 0.42 + absPos.y * 0.25;
        float sway = sin(phase) * 0.045 + sin(phase * 2.37 + 1.3) * 0.020;
        float weight = (id > 100.5)
            ? smoothstep(0.25, 1.0, fract(absPos.y + 0.001)) : 1.0;
        playerPos.x += sway * wind * weight;
        playerPos.z += cos(phase * 0.83) * 0.032 * wind * weight;
        playerPos.y += sin(phase * 1.71) * 0.012 * weight;
    }
#endif

    vec4 clip = gl_ProjectionMatrix * shadowModelView * vec4(playerPos, 1.0);
    clip.xy = distortShadow(clip.xy / clip.w) * clip.w;
    gl_Position = clip;
}
