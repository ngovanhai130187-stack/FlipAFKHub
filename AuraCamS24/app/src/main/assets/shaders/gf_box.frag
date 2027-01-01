#version 300 es
#include common.glsl
uniform sampler2D uT0, uT1, uT2, uT3;
uniform ivec2 uDir; uniform int uRadius;
layout(location = 0) out vec4 o0; layout(location = 1) out vec4 o1;
layout(location = 2) out vec4 o2; layout(location = 3) out vec4 o3;
void main() {
    ivec2 c = ivec2(gl_FragCoord.xy), m = textureSize(uT0, 0) - 1;
    vec4 a = vec4(0), b = vec4(0), d = vec4(0), e = vec4(0);
    for (int i = -uRadius; i <= uRadius; i++) {
        ivec2 q = clamp(c + uDir * i, ivec2(0), m);
        a += texelFetch(uT0, q, 0); b += texelFetch(uT1, q, 0); d += texelFetch(uT2, q, 0); e += texelFetch(uT3, q, 0);
    }
    float k = 1.0 / float(2 * uRadius + 1);
    o0 = a * k; o1 = b * k; o2 = d * k; o3 = e * k;
}
