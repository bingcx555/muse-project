#version 330 compatibility
#include "/lib/util.glsl"

uniform mat4 gbufferModelViewInverse;

out vec3 worldDir;
out vec4 glcolor;

void main() {
    gl_Position = ftransform();
    vec3 viewPos = (gl_ModelViewMatrix * gl_Vertex).xyz;
    worldDir = normalize(mat3(gbufferModelViewInverse) * viewPos);
    glcolor = gl_Color;
}
