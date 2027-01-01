#version 300 es
#include common.glsl
// Phông nền: cắt vừa khung, rồi xóa phông bằng đĩa tròn để đốm sáng thành bokeh.
uniform sampler2D uTex; uniform vec2 uScale, uOffset, uRadius; uniform int uTaps;
in vec2 vUv; out vec4 o;
void main() {
    vec2 uv = vUv * uScale + uOffset;
    if (uRadius.y < 0.0006) { o = vec4(texture(uTex, uv).rgb, 1.0); return; }
    vec3 s = vec3(0); float t = 0.0, j = hash12(gl_FragCoord.xy) * 6.283;
    for (int i = 0; i < uTaps; i++) {
        float r = sqrt((float(i) + 0.5) / float(uTaps)), a = float(i) * 2.39996 + j * 0.25;
        vec3 c = toLinear(textureLod(uTex, uv + vec2(cos(a), sin(a)) * r * uRadius, 1.0).rgb);
        float w = 1.0 + 5.0 * smoothstep(0.35, 1.0, luma(c)); s += c * w; t += w;
    }
    o = vec4(toSrgb(s / t), 1.0);
}
