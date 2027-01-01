#version 300 es
#include common.glsl
// Nhòe Gauss tách trục. uStep là bước lấy mẫu theo uv, uSigma tính bằng số bước.
uniform sampler2D uTex; uniform vec2 uStep; uniform float uSigma;
in vec2 vUv; out vec4 o;
void main() {
    vec4 s = vec4(0); float t = 0.0;
    for (int i = -12; i <= 12; i++) { float x = float(i); float w = exp(-0.5 * x * x / (uSigma * uSigma)); s += w * texture(uTex, vUv + uStep * x); t += w; }
    o = s / t;
}
