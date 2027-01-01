#version 300 es
#include common.glsl
// r: alpha, g: alpha để nhòe rộng, b: độ sáng người cho viền sáng
uniform sampler2D uSrc, uAb, uMask;
in vec2 vUv; out vec4 o;
#include matte.glsl
void main() { vec3 c = texture(uSrc, vUv).rgb; float a = matte(vUv, c, 1.0); o = vec4(a, a, luma(c) * a, 1.0); }
