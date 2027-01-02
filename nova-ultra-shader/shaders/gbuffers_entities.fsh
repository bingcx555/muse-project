#version 330 compatibility
#include "/lib/common.glsl"

uniform sampler2D gtexture;
uniform sampler2D specular;
uniform float alphaTestRef;

in vec2 texcoord;
in vec2 lmcoord;
in vec4 glcolor;
in vec3 normalW;
in vec4 tangentW;
in vec3 worldPos;
in vec2 midTexCoord;
in vec2 tileHalfSize;
in float entityId;
in vec2 screenPos;

/* RENDERTARGETS: 0,1,2 */
layout(location = 0) out vec4 outColor;
layout(location = 1) out vec4 outNormal;
layout(location = 2) out vec4 outAlbedo;

void main() {
    vec4 color = texture(gtexture, texcoord) * glcolor;
    if (color.a < alphaTestRef) discard;

    vec4 specTex = texture(specular, texcoord);
    float roughness = 0.68;
    float metalness = 0.0;
    float emissive = 0.0;
    if (specTex.r > 0.004 || specTex.a > 0.004) {
        roughness = clamp(1.0 - specTex.r, 0.05, 1.0);
        metalness = step(0.9, specTex.g);
        emissive = specTex.a * 1.8;
    }

    Surface s;
    s.albedo = toLinear(color.rgb);
    s.normal = normalize(normalW);
    s.roughness = roughness;
    s.metalness = metalness;
    s.emissive = emissive;
    s.sss = 0.22; // soft wrap light on mobs/players

    vec3 lit = shadeSurface(s, worldPos, lmcoord);
    outColor = vec4(lit, color.a);
    outNormal = vec4(s.normal * 0.5 + 0.5, s.roughness);
    outAlbedo = vec4(s.albedo, s.metalness);
}
