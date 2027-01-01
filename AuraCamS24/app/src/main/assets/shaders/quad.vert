#version 300 es
// Một tam giác phủ kín khung. Mọi ảnh trong app dùng chung quy ước: v = 0 là mép trên.
uniform float uFlip; // 1 khi vẽ ra màn hình
out vec2 vUv;
void main() {
    vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
    vUv = vec2(p.x, mix(p.y, 1.0 - p.y, uFlip));
    gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
}
