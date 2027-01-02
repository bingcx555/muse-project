#version 330 compatibility
#include "/lib/common.glsl"

in vec3 worldDir;
in vec4 glcolor;

/* RENDERTARGETS: 0,1,2 */
layout(location = 0) out vec4 outColor;
layout(location = 1) out vec4 outNormal;
layout(location = 2) out vec4 outAlbedo;

void main() {
    vec3 dir = normalize(worldDir);
    vec3 col = skyRadiance(dir);
    // Vanilla star quads arrive here too; they sample the same sky, so they
    // vanish into it and our procedural stars take over.
    outColor = vec4(col, 1.0);
    outNormal = vec4(dir * 0.5 + 0.5, 1.0);
    outAlbedo = vec4(0.0, 0.0, 0.0, 0.0);
}
