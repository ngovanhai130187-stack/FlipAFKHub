// Các lớp không khí. Một phần nằm sau người, một phần bay trước ống kính.
vec3 particles(vec2 uv, float cells, float size, float soft, float speed, float salt) {
    vec2 q = uv * vec2(uAspect, 1.0) * cells; q.y += uTime * speed * cells; q.x += 0.25 * sin(uTime * 0.35 + q.y * 0.7); vec2 id = floor(q); vec3 s = vec3(0);
    for (int j = -1; j <= 1; j++) for (int i = -1; i <= 1; i++) {
        vec2 c = id + vec2(i, j), h = hash22(c + salt), k = hash22(c + salt + 57.0);
        if (k.x > 0.55) continue;
        float r = size * (0.45 + 0.9 * k.y), d = length(q - c - h), tw = 0.55 + 0.45 * sin(uTime * (0.8 + 1.7 * h.x) + 6.28 * k.y);
        s += (1.0 - smoothstep(r * (1.0 - soft), r, d)) * tw * mix(0.75, 1.0, smoothstep(0.55 * r, 0.95 * r, d) * (1.0 - soft)) * (0.5 + 0.5 * h.y);
    }
    return s;
}
vec3 fxTint() { return uLightColor / max(max(uLightColor.r, max(uLightColor.g, uLightColor.b)), 0.01); }
float beams(vec2 uv) {
    // Nhiễu lấy trên vòng tròn đơn vị nên không có đường nối như khi dùng góc.
    vec2 d = (uv - uLightPos) * vec2(uAspect, 1.0); float r = length(d); vec2 k = d / max(r, 1e-3);
    float n = vnoise(k * 7.0 + 40.0 + uTime * 0.03) * 0.6 + vnoise(k * 17.0 + 90.0 - uTime * 0.04) * 0.4;
    return smoothstep(0.35, 0.95, n) * exp(-r * 1.7) * smoothstep(0.05, 0.35, r);
}
float mist(vec2 uv, float t) { return smoothstep(0.35, 0.80, fbm(uv * vec2(2.2 * uAspect, 4.5) + vec2(t, 0.0))) * smoothstep(0.40, 0.95, uv.y); }
vec4 petals(vec2 uv, float cells, float size, float salt) {
    vec2 q = uv * vec2(uAspect, 1.0) * cells; q.y -= uTime * 0.07 * cells; q.x -= uTime * 0.03 * cells; vec2 id = floor(q); vec4 s = vec4(0);
    for (int j = -1; j <= 1; j++) for (int i = -1; i <= 1; i++) {
        vec2 c = id + vec2(i, j), h = hash22(c + salt), k = hash22(c + salt + 13.0); if (k.x > 0.5) continue;
        float an = 6.28 * k.y + uTime * (0.6 + h.x), ca = cos(an), sa = sin(an); vec2 d = q - c - h; d = vec2(d.x * ca + d.y * sa, (d.y * ca - d.x * sa) / (0.35 + 0.4 * abs(sin(an * 0.7 + h.y * 6.0))));
        // Cánh thuôn một đầu, mép mềm, mỗi cánh sáng tối khác nhau.
        d.x *= 1.0 + 0.55 * d.y / size; float cover = 1.0 - smoothstep(size * 0.55, size, length(d));
        s = mix(s, vec4(vec3(1.0, 0.60 + 0.2 * h.y, 0.68 + 0.15 * h.y) * (0.65 + 0.45 * abs(ca)), 1.0), cover);
    }
    return s;
}
vec3 fxBack(vec3 c, vec2 uv) {
    vec3 t = fxTint();
    if (uFx.x > 0.0) c += t * particles(uv, 15.0, 0.060, 0.9, 0.010, 3.0) * uFx.x * 0.9;
    if (uFx.y > 0.0) c += t * particles(uv, 5.0, 0.28, 0.14, 0.006, 11.0) * uFx.y * 0.14;
    if (uFx.z > 0.0) c += uLightColor * beams(uv) * uFx.z * 0.30;
    if (uFx.w > 0.0) c = mix(c, (uAmbient + uLightColor * 0.3) * 0.45, mist(uv, uTime * 0.03) * uFx.w * 0.60);
    if (uPetal > 0.0) { vec4 k = petals(uv, 13.0, 0.13, 5.0); c = mix(c, k.rgb / max(k.a, 0.01) * (uAmbient + uLightColor * 0.5) * 0.6, k.a * uPetal * 0.9); }
    return c;
}
vec3 fxFront(vec3 c, vec2 uv, float a) {
    vec3 t = fxTint();
    if (uFx.x > 0.0) c += t * particles(uv + 0.37, 8.0, 0.065, 0.95, 0.016, 29.0) * uFx.x * 0.55;
    if (uFx.y > 0.0) c += t * particles(uv + 0.71, 3.0, 0.24, 0.20, 0.008, 41.0) * uFx.y * 0.05;
    if (uFx.z > 0.0) c += uLightColor * beams(uv) * uFx.z * 0.10 * a;
    if (uFx.w > 0.0) c = mix(c, (uAmbient + uLightColor * 0.3) * 0.45, mist(uv + 0.5, uTime * 0.05) * uFx.w * 0.28 * smoothstep(0.6, 1.0, uv.y));
    if (uPetal > 0.0) { vec4 k = petals(uv + 0.4, 5.0, 0.085, 17.0); c = mix(c, k.rgb / max(k.a, 0.01) * (uAmbient + uLightColor * 0.6) * 0.65, k.a * uPetal * 0.6); }
    return c;
}
