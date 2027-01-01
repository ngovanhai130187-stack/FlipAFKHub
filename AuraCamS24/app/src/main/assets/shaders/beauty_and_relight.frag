#version 300 es
#include common.glsl
// Lượt vẽ chính: làm đẹp -> khớp sáng/màu -> chiếu sáng lại -> ghép nền -> hiệu ứng -> LUT -> hạt.
uniform sampler2D uSrc, uAb, uMask, uParts;      // ảnh gốc, hệ số alpha, mặt nạ thô, vùng cơ thể
uniform sampler2D uFg, uOldBg, uShape, uWide;    // màu người, màu nền cũ, alpha nhòe hẹp / rộng
uniform sampler2D uSkinS, uSkinL;                // da nhòe nhẹ / nhòe rộng
uniform sampler2D uFaceN, uFaceF;                // pháp tuyến khuôn mặt; mắt, môi, hàm, bọng mắt
uniform sampler2D uBg, uEnv;                     // phông nền, phông nền nhòe rộng
uniform sampler3D uLut;
uniform vec4 uFaceBox;                           // x0, y0, rộng, cao (0..1); rộng = 0 là không có mặt
uniform vec4 uJaw;                               // tâm x, y; nửa rộng mặt; lực bóp hàm
uniform vec2 uJawAxis;
uniform vec4 uBeauty;                            // mịn da, sáng mắt, đều màu, khối mặt
uniform vec3 uSkinMean;
uniform vec3 uGain; uniform float uGamma, uSat;  // khớp phơi sáng, cân bằng trắng, tương phản, bão hòa
uniform vec3 uLightDir, uLightColor, uAmbient;   // y hướng xuống, z hướng về máy ảnh
uniform vec3 uShadowTint;
uniform vec4 uRelight;                           // chiếu lại, viền sáng, ánh nền quấn viền, sương
uniform vec2 uLightPos;
uniform vec4 uFx; uniform float uPetal;          // bụi sáng, bokeh, tia sáng, sương
uniform vec4 uFeet;                              // bóng chân: x, y, nửa rộng, độ đậm
uniform float uFall, uGrain, uBgNoise, uLutMix, uAspect, uTime, uSplit, uScene, uSeed;
uniform vec2 uOut;
in vec2 vUv; out vec4 o;
#include matte.glsl
#include fx.glsl

// Bóp nhẹ hai bên hàm theo trục khuôn mặt; nền đã thay nên không lộ méo.
vec2 warp(vec2 uv) {
    if (uJaw.w <= 0.0) return uv;
    vec2 d = (uv - uJaw.xy) * vec2(uAspect, 1.0), ax = uJawAxis, ay = vec2(-ax.y, ax.x);
    vec2 q = vec2(dot(d, ax), dot(d, ay)) / uJaw.z;
    float x = abs(q.x), fx = smoothstep(0.15, 0.85, x) * (1.0 - smoothstep(1.0, 2.1, x)), fy = smoothstep(-0.25, 0.65, q.y) * (1.0 - smoothstep(1.0, 1.9, q.y));
    return uv + ax * sign(q.x) * fx * fy * uJaw.w * uJaw.z / vec2(uAspect, 1.0);
}

vec3 beautify(vec2 p, vec3 c, vec4 parts, vec4 feat) {
    float skin = clamp(max(parts.g, parts.b) * 1.3 - 0.15, 0.0, 1.0) * (1.0 - clamp(feat.r + feat.g, 0.0, 1.0));
    vec3 s = texture(uSkinS, p).rgb, l = texture(uSkinL, p).rgb, mid = s - l;
    // Bỏ dải giữa (đốm, loang, quầng), giữ nguyên dải mịn c - s là lỗ chân lông và sợi lông.
    float keep = smoothstep(0.05, 0.16, abs(luma(mid))); // chênh lớn là nét khuôn mặt, không phải khuyết điểm
    c -= mid * (1.0 - keep) * 0.85 * uBeauty.x * skin;
    vec3 tone = uSkinMean * (luma(l) / max(luma(uSkinMean), 0.02));
    c += (tone - l) * 0.42 * uBeauty.z * skin * smoothstep(0.05, 0.25, luma(l));
    c += feat.a * uBeauty.z * 0.05 * skin;
    float y = luma(c);
    float white = feat.r * smoothstep(0.18, 0.55, y);          // lòng trắng và đốm sáng mắt
    c = mix(c, mix(vec3(y), c, 0.72) * 1.22, white * uBeauty.y * 0.8);
    c = mix(c, (c - 0.35) * 1.14 + 0.37, feat.r * (1.0 - white) * uBeauty.y * 0.5);
    c *= 1.0 - feat.b * 0.16 * uBeauty.w;                      // tạo khối dọc viền hàm
    return clamp(c, 0.0, 1.0);
}

vec3 lut(vec3 c) { float n = float(textureSize(uLut, 0).x); return mix(c, texture(uLut, c * (n - 1.0) / n + 0.5 / n).rgb, uLutMix); }

float grainAt(vec2 px) { // hạt phim: nhiễu mịn cỡ 1,5 điểm ảnh ở khổ 12 MP
    vec2 q = px * (3000.0 / uOut.x) / 1.6; return (vnoise(q + uSeed) + vnoise(q * 1.9 + uSeed + 31.0) - 1.0);
}

void main() {
    if (vUv.x < uSplit) { o = vec4(texture(uSrc, vUv).rgb, 1.0); return; }
    vec2 p = warp(vUv);
    vec3 I = texture(uSrc, p).rgb; vec4 parts = texture(uParts, p);
    vec2 f = uFaceBox.z > 0.0 ? (p - uFaceBox.xy) / uFaceBox.zw : vec2(-1.0);
    bool onFace = all(greaterThan(f, vec2(0.0))) && all(lessThan(f, vec2(1.0)));
    vec4 feat = onFace ? texture(uFaceF, f) : vec4(0.0), fn = onFace ? texture(uFaceN, f) : vec4(0.0);

    if (uScene < 0.5) { // không thay nền: chỉ làm đẹp, hiệu ứng nhẹ và màu
        vec3 c = toLinear(beautify(p, I, parts, feat)); c = fxFront(fxBack(c, vUv), vUv, 0.0);
        c = lut(clamp(toSrgb(c), 0.0, 1.0)); o = vec4(c + grainAt(gl_FragCoord.xy) * uGrain, 1.0); return;
    }

    float hair = clamp(parts.r * 1.5, 0.0, 1.0), a = matte(p, I, hair);
    // Lấy lại màu thật ở viền: bỏ phần nền cũ còn dính trong điểm ảnh bán trong suốt.
    vec4 fb = texture(uFg, p), bb = texture(uOldBg, p);
    vec3 Fb = fb.rgb / max(fb.a, 1e-3), Bb = bb.rgb / max(bb.a, 1e-3);
    vec3 F = clamp(Fb + a * (I - a * Fb - (1.0 - a) * Bb), 0.0, 1.0);
    F = mix(F, I, smoothstep(0.96, 1.0, a));
    F = beautify(p, F, parts, feat);

    vec3 bg = toLinear(texture(uBg, vUv).rgb), env = toLinear(texture(uEnv, vUv).rgb);
    vec2 shape = vec2(texture(uShape, p).r, texture(uWide, p).g);

    // Khớp phơi sáng, nhiệt độ màu, tương phản.
    vec3 L = toLinear(F) * uGain; float y = max(luma(L), 1e-5);
    L *= pow(y / 0.18, uGamma - 1.0); L = mix(vec3(luma(L)), L, uSat);

    // Pháp tuyến: khuôn mặt lấy từ lưới 3D, phần còn lại phồng lên từ hình bóng người.
    vec2 e = vec2(0.012 / uAspect, 0.012);
    vec2 g = vec2(texture(uWide, p + vec2(e.x, 0)).g - texture(uWide, p - vec2(e.x, 0)).g, texture(uWide, p + vec2(0, e.y)).g - texture(uWide, p - vec2(0, e.y)).g);
    vec3 N = normalize(vec3(-g * 6.0, 0.62)); N = normalize(mix(N, fn.xyz * 2.0 - 1.0, fn.a * 0.85));
    float w = 0.25, nl = max((dot(N, uLightDir) + w) / (1.0 + w), 0.0), flat0 = max((uLightDir.z + w) / (1.0 + w), 0.0);
    vec3 shade = (uAmbient + uLightColor * nl) / max(luma(uAmbient + uLightColor * flat0), 0.05);
    shade = mix(vec3(luma(shade)), shade, 0.45); // màu đã khớp ở trên, ở đây chủ yếu là sáng tối
    L *= mix(vec3(1.0), clamp(shade, 0.35, 2.6), uRelight.x);
    vec3 side = toLinear(texture(uEnv, clamp(vUv + N.xy * 0.30, 0.0, 1.0)).rgb); float sl = max(luma(side), 1e-3);
    L *= mix(vec3(1.0), clamp(side / sl, 0.5, 1.8), 0.22 * uRelight.x);

    L *= 1.0 - uFall * smoothstep(0.35, 1.0, vUv.y); // cảnh đêm: ánh sáng dồn ở mặt, tối dần xuống thân

    // Viền sáng: chỉ ở mép quay về phía nguồn sáng, bám theo sợi tóc và nếp áo.
    vec2 dir = normalize(uLightDir.xy + 1e-4) / vec2(uAspect, 1.0);
    float open = 1.0 - texture(uShape, p + dir * 0.011).r, open2 = 1.0 - texture(uWide, p + dir * 0.030).g;
    float rim = a * (pow(clamp(open, 0.0, 1.0), 1.4) * 0.95 + open2 * open2 * 0.35), detail = 0.35 + 1.5 * smoothstep(0.0, 0.6, luma(F));
    vec3 behind = toLinear(texture(uEnv, clamp(vUv + dir * 0.10, 0.0, 1.0)).rgb);
    L += uLightColor * (0.20 + 0.75 * luma(behind)) * rim * detail * (0.75 + 0.6 * hair) * uRelight.y;

    // Ánh nền quấn quanh mép, sương che, vùng tối ngả theo màu bóng của cảnh.
    float skirt = clamp(1.0 - shape.r * 0.35 - shape.g * 0.65, 0.0, 1.0);
    L += env * a * skirt * skirt * (0.5 + 1.6 * luma(F)) * 1.7 * uRelight.z;
    L = mix(L, env, uRelight.w * (0.35 + 0.65 * (1.0 - shape.g)));
    L += uShadowTint * exp(-luma(L) * 30.0) * uRelight.x * 0.6;

    // Bóng dưới chân khi thấy cả người.
    if (uFeet.w > 0.0) { vec2 q = (vUv - uFeet.xy) * vec2(uAspect, 1.0) / vec2(uFeet.z * uAspect, uFeet.z * uAspect * 0.22); bg *= 1.0 - uFeet.w * exp(-dot(q, q) * 1.3); }

    bg = toLinear(clamp(toSrgb(bg) + grainAt(gl_FragCoord.xy + 91.0) * uBgNoise, 0.0, 1.0)); // nền thêm nhiễu bằng nhiễu của máy ảnh
    vec3 c = mix(fxBack(bg, vUv), L, a);
    c = fxFront(c, vUv, a);
    c = c / (1.0 + max(c - 0.8, 0.0)); // nén vùng cháy cho mềm
    c = lut(clamp(toSrgb(c), 0.0, 1.0));
    c += grainAt(gl_FragCoord.xy) * uGrain * (1.15 - 0.7 * luma(c));
    o = vec4(clamp(c + (hash12(gl_FragCoord.xy) - 0.5) / 255.0, 0.0, 1.0), 1.0);
}
