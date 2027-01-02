#version 330 compatibility
#include "/lib/util.glsl"

in vec3 mc_Entity;
in vec2 mc_midTexCoord;
in vec4 at_tangent;

uniform mat4 gbufferModelViewInverse;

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
    worldPos = (gbufferModelViewInverse * vec4(viewPos, 1.0)).xyz;
    normalW = normalize(mat3(gbufferModelViewInverse) * (gl_NormalMatrix * gl_Normal));
    vec3 tangentView = gl_NormalMatrix * at_tangent.xyz;
    float tLen = length(tangentView);
    tangentW = vec4(tLen > 0.01
        ? normalize(mat3(gbufferModelViewInverse) * tangentView)
        : vec3(1.0, 0.0, 0.0), at_tangent.w);

    gl_Position = ftransform();
    screenPos = gl_Position.xy / max(gl_Position.w, 1e-6) * 0.5 + 0.5;
}
