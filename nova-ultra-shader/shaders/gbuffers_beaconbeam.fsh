#version 330 compatibility
#include "/lib/common.glsl"

uniform sampler2D gtexture;

in vec2 texcoord;
in vec2 lmcoord;
in vec4 glcolor;
in vec3 normalW;
in vec3 worldPos;

/* RENDERTARGETS: 0 */
layout(location = 0) out vec4 outColor;

void main() {
    vec4 color = texture(gtexture, texcoord) * glcolor;
    float pulse = 0.85 + 0.30 * sin(frameTimeCounter * 2.4 - worldPos.y * 0.35);
    outColor = vec4(toLinear(color.rgb) * 2.6 * pulse * EMISSIVE_STRENGTH, color.a);
}
