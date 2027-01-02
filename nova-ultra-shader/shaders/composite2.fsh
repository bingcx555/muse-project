#version 330 compatibility
#include "/lib/common.glsl"

uniform sampler2D colortex0;
uniform sampler2D colortex3;
uniform sampler2D depthtex0;
uniform mat4 gbufferPreviousModelView;
uniform mat4 gbufferPreviousProjection;
uniform vec3 previousCameraPosition;

in vec2 texcoord;

/* RENDERTARGETS: 0 */
layout(location = 0) out vec4 outColor;

vec3 viewPosFromDepth(vec2 uv, float depth) {
    vec4 ndc = vec4(uv * 2.0 - 1.0, depth * 2.0 - 1.0, 1.0);
    vec4 view = gbufferProjectionInverse * ndc;
    return view.xyz / view.w;
}
float linearDepth(float depth) {
    return (2.0 * near * far) / (far + near - (depth * 2.0 - 1.0) * (far - near));
}

void main() {
    vec3 color = texture(colortex0, texcoord).rgb;
    float depth = texture(depthtex0, texcoord).r;

#if MOTION_BLUR == 1
    if (depth < 0.9999) {
        vec3 viewPos = viewPosFromDepth(texcoord, depth);
        vec3 worldPos = mat3(gbufferModelViewInverse) * viewPos;
        vec3 prevWorld = worldPos + (cameraPosition - previousCameraPosition);
        vec4 prevClip = gbufferPreviousProjection * gbufferPreviousModelView
                      * vec4(prevWorld, 1.0);
        vec2 prevUV = prevClip.xy / max(prevClip.w, 1e-6) * 0.5 + 0.5;
        vec2 velocity = (texcoord - prevUV);
        float velLen = length(velocity);
        if (velLen > 0.0008) {
            velocity *= min(1.0, 0.045 / velLen) * 0.72;
            vec3 accum = color;
            for (int i = 1; i < 12; i++) {
                float f = float(i) / 11.0 - 0.5;
                accum += texture(colortex0, texcoord + velocity * f).rgb;
            }
            color = accum / 12.0;
        }
    }
#endif

#if DOF == 1
    {
        // Focus on whatever is at screen centre, like a camera AF point.
        float focusDepth = 0.0;
        for (int x = -1; x <= 1; x++) {
            for (int y = -1; y <= 1; y++) {
                vec2 uv = vec2(0.5) + vec2(float(x), float(y)) * 0.012;
                focusDepth += linearDepth(texture(depthtex0, uv).r);
            }
        }
        focusDepth /= 9.0;
        float sceneDepth = depth >= 0.9999 ? far : linearDepth(depth);
        float coc = clamp(abs(sceneDepth - focusDepth) / max(focusDepth, 1.0), 0.0, 1.0);
        coc = smoothstep(0.06, 0.85, coc);
        if (coc > 0.01) {
            vec2 texel = 1.0 / vec2(viewWidth, viewHeight);
            float radius = coc * 13.0;
            vec3 accum = color;
            float total = 1.0;
            float rot = hash12(gl_FragCoord.xy) * 6.28318;
            for (int i = 0; i < 16; i++) {
                float angle = rot + float(i) * 2.39996;
                float r = radius * sqrt((float(i) + 0.5) / 16.0);
                vec2 offset = vec2(cos(angle), sin(angle)) * r * texel;
                accum += texture(colortex0, texcoord + offset).rgb;
                total += 1.0;
            }
            color = mix(color, accum / total, coc * 0.92);
        }
    }
#endif

    color += texture(colortex3, texcoord).rgb;
    outColor = vec4(color, 1.0);
}
