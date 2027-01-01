#version 300 es
#include common.glsl
// Bộ lọc dẫn hướng (guided filter), bước 1: các tích cần lấy trung bình.
// I là ảnh gốc, p là mặt nạ thô của mô hình. Trừ 0.5 để giữ độ chính xác.
uniform sampler2D uSrc, uMask;
in vec2 vUv;
layout(location = 0) out vec4 o0; layout(location = 1) out vec4 o1;
layout(location = 2) out vec4 o2; layout(location = 3) out vec4 o3;
void main() {
    vec3 I = texture(uSrc, vUv).rgb - 0.5; float p = texture(uMask, vUv).r - 0.5;
    o0 = vec4(I, p); o1 = vec4(I * p, 0.0);
    o2 = vec4(I.r * I.r, I.r * I.g, I.r * I.b, I.g * I.g); o3 = vec4(I.g * I.b, I.b * I.b, 0.0, 0.0);
}
