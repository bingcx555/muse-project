#version 330 compatibility
#include "/lib/util.glsl"

// Vanilla square sun / textured moon are replaced by the procedural
// sun disc and phased moon in gbuffers_skybasic.
in vec2 texcoord;
in vec2 lmcoord;
in vec4 glcolor;
in vec3 normalW;
in vec3 worldPos;

/* RENDERTARGETS: 0 */
layout(location = 0) out vec4 outColor;

void main() {
    discard;
}
