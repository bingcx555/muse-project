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
    if (color.a < 0.02) discard;
    // Rain/snow catches sky and torch light instead of flat grey.
    vec3 light = atmosphereColor(vec3(0.0, 1.0, 0.0)) * (0.35 + 0.65 * lmcoord.y)
               + vec3(1.0, 0.55, 0.25) * pow(saturate(lmcoord.x), 2.0) * 1.2;
    outColor = vec4(toLinear(color.rgb) * light * 1.6, color.a * 0.85);
}
