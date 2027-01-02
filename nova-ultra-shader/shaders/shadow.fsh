#version 330 compatibility
#include "/lib/util.glsl"

uniform sampler2D gtexture;

in vec2 texcoord;
in vec4 glcolor;
in float entityId;

/* RENDERTARGETS: 0 */
layout(location = 0) out vec4 shadowColor;

void main() {
    vec4 color = texture(gtexture, texcoord) * glcolor;
    if (color.a < 0.1) discard;
    // Water casts a soft blue-green tint instead of a black shadow.
    if (entityId > 101.5 && entityId < 102.5) {
        shadowColor = vec4(0.25, 0.55, 0.70, 0.45);
    } else {
        shadowColor = color;
    }
}
