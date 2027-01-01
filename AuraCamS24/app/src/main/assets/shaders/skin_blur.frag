#version 300 es
#include common.glsl
// Nhòe chỉ trong vùng da và dừng ở cạnh (mắt, mũi, tóc) để không lem màu.
uniform sampler2D uTex, uParts; uniform vec2 uStep; uniform float uSigma, uRange;
in vec2 vUv; out vec4 o;
void main() {
    vec3 c = texture(uTex, vUv).rgb, s = vec3(0); float t = 1e-4;
    for (int i = -12; i <= 12; i++) {
        float x = float(i); vec2 q = vUv + uStep * x; vec3 v = texture(uTex, q).rgb; vec4 m = texture(uParts, q); vec3 d = v - c;
        float w = exp(-0.5 * x * x / (uSigma * uSigma) - dot(d, d) / (2.0 * uRange * uRange)) * (0.02 + max(m.g, m.b)); s += w * v; t += w;
    }
    o = vec4(s / t, 1.0);
}
