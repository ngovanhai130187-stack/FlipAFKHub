#version 300 es
#include common.glsl
// Tách màu người / màu nền cũ, nhân sẵn alpha, để lát nữa lấy lại màu thật của sợi tóc.
uniform sampler2D uSrc, uAb, uMask; uniform float uSide;
in vec2 vUv; out vec4 o;
#include matte.glsl
void main() { vec3 c = texture(uSrc, vUv).rgb; float a = matte(vUv, c, 0.0); a = mix(1.0 - a, a, uSide); a *= a; o = vec4(c * a, a); }
