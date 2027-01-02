#version 330 compatibility
#include "/lib/common.glsl"

uniform sampler2D gtexture;
uniform float alphaTestRef;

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
    vec3 albedo = toLinear(color.rgb);
    float light = 0.22 + 0.78 * pow(saturate(lmcoord.y), 1.2) * (0.25 + 0.75 * dayFactorOf(sunDirWorld()));
    light += pow(saturate(lmcoord.x), 2.0) * 1.4;
    outColor = vec4(albedo * light, color.a);
}
