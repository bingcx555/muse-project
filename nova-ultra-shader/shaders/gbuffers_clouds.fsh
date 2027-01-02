#version 330 compatibility
#include "/lib/util.glsl"

// Vanilla flat clouds are replaced by the raymarched volumetric cloud
// layer in composite. When volumetric clouds are disabled in settings,
// a soft 2D fallback is drawn by composite instead.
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
