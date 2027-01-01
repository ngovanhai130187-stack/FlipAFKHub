#version 300 es
#include common.glsl
uniform sampler2D uTex; uniform vec4 uRect;
in vec2 vUv; out vec4 o;
void main() { o = texture(uTex, uRect.xy + vUv * uRect.zw); }
