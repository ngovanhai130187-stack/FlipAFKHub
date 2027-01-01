// alpha ở độ phân giải đầy đủ. hair = 1 giữ bán trong suốt cho tóc, 0 cho viền áo gọn hơn.
float matte(vec2 uv, vec3 I, float hair) {
    vec4 ab = texture(uAb, uv);
    float a = clamp(dot(ab.rgb, I - 0.5) + ab.a + 0.5, 0.0, 1.0), coarse = texture(uMask, uv).g;
    a = mix(a, 1.0, smoothstep(0.90, 0.995, coarse));
    a *= smoothstep(0.004, 0.10, coarse);
    return mix(smoothstep(0.12, 0.88, a), smoothstep(0.06, 0.94, a), hair);
}
