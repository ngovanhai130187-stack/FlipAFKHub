#version 300 es
#include common.glsl
// Bước 2: với mỗi vùng tìm a, b sao cho alpha = dot(a, I) + b.
uniform sampler2D uT0, uT1, uT2, uT3; uniform float uEps;
out vec4 o;
void main() {
    ivec2 c = ivec2(gl_FragCoord.xy);
    vec4 m = texelFetch(uT0, c, 0); vec3 ip = texelFetch(uT1, c, 0).rgb; vec4 v = texelFetch(uT2, c, 0), w = texelFetch(uT3, c, 0);
    vec3 cov = ip - m.rgb * m.a;
    float rr = v.x - m.r * m.r + uEps, rg = v.y - m.r * m.g, rb = v.z - m.r * m.b, gg = v.w - m.g * m.g + uEps, gb = w.x - m.g * m.b, bb = w.y - m.b * m.b + uEps;
    float A = gg * bb - gb * gb, B = gb * rb - rg * bb, C = rg * gb - gg * rb;
    float det = rr * A + rg * B + rb * C;
    vec3 a = abs(det) < 1e-12 ? vec3(0) : vec3(
        A * cov.r + B * cov.g + C * cov.b,
        B * cov.r + (rr * bb - rb * rb) * cov.g + (rb * rg - rr * gb) * cov.b,
        C * cov.r + (rb * rg - rr * gb) * cov.g + (rr * gg - rg * rg) * cov.b) / det;
    o = vec4(a, m.a - dot(a, m.rgb));
}
