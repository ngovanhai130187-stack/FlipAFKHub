# Sáu cảnh của AuraCam. File này được render_scenes.py nạp vào, không chạy riêng.
# Chừa khoảng giữa, từ 1,5 m tới chừng 6 m, cho người đứng.

def clear(w): return lambda x, y, rs: abs(x) > w * (0.6 + 0.5 * rs.uniform())

def forest(trees, zf, n, xr, yr, gap, seed, s=(0.8, 1.3), near=()):
    rs = np.random.RandomState(seed); put = []
    for x, y, k, sc in near: plant(trees[k % len(trees)], (x, y, float(zf(x, y)) - 0.1), rs.uniform(0, 6.28), sc); put.append((x, y))
    tries = 0
    while len(put) < n and tries < 9000:
        tries += 1; y = rs.uniform(*yr); x = rs.uniform(-1, 1) * min(xr, 3 + y * 0.6)
        if abs(x) < gap(y) or any((x - a) ** 2 + (y - b) ** 2 < 3.2 for a, b in put): continue
        put.append((x, y)); plant(trees[rs.randint(len(trees))], (x, y, float(zf(x, y)) - 0.1), rs.uniform(0, 6.28), rs.uniform(*s))

def fairy_glade(name):
    """Trảng rừng cổ tích lúc nắng xiên, nguồn sáng vàng ở trên bên phải, phía sau người."""
    reset(3); camera(1.5); world((0.55, 0.68, 0.62), 1.0)
    zf = lambda x, y: gz(x, y, 0.16, 4, 1.3)
    soil = surface('soil', (0.045, 0.035, 0.015), (0.11, 0.13, 0.03), 2.2, 0.6, moss=(0.07, 0.13, 0.015)); ground(soil, 0.16, 4, path=1.3)
    bark = surface('bark', (0.06, 0.04, 0.025), (0.20, 0.14, 0.09), 5, 1.0, moss=(0.06, 0.12, 0.012), stretch=(1, 1, 0.22))
    lf = foliage('leaf', (0.07, 0.20, 0.015), (0.24, 0.34, 0.03), 0.55)
    T = [tree(bark, lf, s, 11, 0.36, 0.30, leafn=80000, leafsize=0.085, spread=0.42) for s in (1, 2, 3)]
    forest(T, zf, 46, 24, (11, 46), lambda y: 2.6 + y * 0.03, 8, near=[(-3.1, 7.2, 0, 1.25), (3.9, 9.0, 1, 1.15), (-5.5, 11, 2, 1.2)])
    g = [blades(foliage('grass', (0.07, 0.19, 0.012), (0.20, 0.34, 0.03)), s, 110, 0.27) for s in range(4)]
    scatter(g, 9000, zf, y=(1.2, 24), s=(0.6, 1.4), keep=lambda x, y, r: abs(x) > 0.35 + 0.5 * r.uniform())
    fe = [fern(foliage('fern', (0.05, 0.20, 0.02), (0.14, 0.32, 0.03)), s) for s in (1, 2, 3)]
    scatter(fe, 240, zf, y=(3, 24), s=(0.6, 1.2), keep=clear(1.9), seed=12)
    for i, c in enumerate([((0.9, 0.75, 0.95), (0.55, 0.30, 0.75)), ((1, 0.95, 0.8), (1, 0.75, 0.25))]):
        rs = np.random.RandomState(40 + i); cen = np.column_stack([rs.normal(0, 0.10, 14), rs.normal(0, 0.10, 14), rs.uniform(0.2, 0.36, 14)])
        fl = mesh('fl', *leaves(cen, 0.012, 130, 0.035, rs, -0.4), foliage('petal%d' % i, *c), link=False)
        scatter([fl], 900, zf, y=(1.8, 18), s=(0.8, 1.3), keep=clear(1.0), seed=20 + i)
    st = surface('stone', (0.10, 0.10, 0.09), (0.30, 0.29, 0.26), 3, 0.7, moss=(0.06, 0.13, 0.015)); R = [rock(st, s) for s in (1, 2)]
    for x, y, s in ((-1.9, 5.2, 0.42), (-2.4, 4.6, 0.26), (2.5, 6.4, 0.5), (2.0, 7.2, 0.25)): obj(R[int(s * 10) % 2], (x, y, float(zf(x, y))), (0, 0, x), s)
    cap = surface('cap', (0.45, 0.03, 0.02), (0.75, 0.10, 0.03), 4, 0.1, 0.4); stem = surface('stem', (0.6, 0.55, 0.45), (0.8, 0.75, 0.62), 4, 0.1)
    for i, (x, y, s) in enumerate([(-1.75, 4.4, 0.34), (-1.55, 4.7, 0.22), (-2.0, 4.2, 0.18), (2.05, 5.6, 0.30), (2.25, 5.3, 0.2)]): plant(mushroom(cap, stem, i), (x, y, float(zf(x, y))), i, s)
    light('SUN', (14, 30, 19), (1.0, 0.74, 0.42), 13, toward=(0, 3, 0), angle=0.02)
    im, a, z = render(name)
    x, y = uv(); d = np.hypot((x - 0.80) * 0.75, y - 0.10); sky = np.array([1.0, 0.78, 0.40]) * (0.55 + 3.6 * np.exp(-d * 6))[..., None]
    fc = np.array([1.0, 0.74, 0.36]) * (0.26 + 0.75 * np.exp(-d * 3.6))[..., None]
    out = fog(im, a, z, sky, fc, 0.0095)
    out += rays(sky * (1 - a[..., None]) + 0.12 * np.maximum(out - 1.0, 0), (0.80, 0.08), 0.20, length=0.8)
    finish(name, out, 0.95, 0.10, contrast=1.06)

def misty_forest(name):
    """Rừng thông sương mù lúc bình minh, sáng dịu phía trên bên trái."""
    reset(5); camera(2.0); world((0.62, 0.72, 0.80), 0.7)
    zf = lambda x, y: gz(x, y, 0.22, 7, 1.2)
    ground(surface('soil', (0.05, 0.035, 0.02), (0.13, 0.10, 0.05), 3, 0.6, moss=(0.06, 0.09, 0.02)), 0.22, 7, path=1.2)
    bark = surface('bark', (0.045, 0.035, 0.028), (0.15, 0.115, 0.09), 6, 1.0, moss=(0.05, 0.08, 0.02), stretch=(1, 1, 0.2))
    lf = foliage('needle', (0.02, 0.06, 0.02), (0.06, 0.12, 0.035), 0.3)
    T = [tree(bark, lf, s, 19, 0.30, 0.34, leafn=80000, leafsize=0.095, spread=0.34, bend=0.02, upward=-0.05) for s in (4, 5, 6)]
    forest(T, zf, 85, 34, (9, 75), lambda y: 1.7 + y * 0.02, 9, near=[(-2.7, 6.4, 0, 1.1), (3.1, 7.6, 1, 1.05), (4.9, 10.5, 2, 1.1), (-4.9, 9.5, 1, 1.0)])
    fe = [fern(foliage('fern', (0.06, 0.13, 0.03), (0.16, 0.22, 0.05)), s) for s in (1, 2, 3)]
    scatter(fe, 1100, zf, y=(1.8, 30), s=(0.5, 1.15), keep=clear(1.25), seed=12)
    g = [blades(foliage('grass', (0.07, 0.11, 0.03), (0.17, 0.19, 0.06)), s, 80, 0.2) for s in range(3)]
    scatter(g, 4200, zf, y=(1.2, 18), s=(0.6, 1.3), keep=clear(0.5))
    R = [rock(surface('stone', (0.07, 0.07, 0.07), (0.22, 0.22, 0.2), 3, 0.7, moss=(0.05, 0.09, 0.02)), s) for s in (1, 2)]
    for x, y, s in ((1.7, 4.6, 0.35), (-1.9, 5.6, 0.45), (2.3, 5.4, 0.2)): obj(R[0 if s > 0.3 else 1], (x, y, float(zf(x, y))), (0, 0, x), s)
    light('SUN', (-12, 26, 20), (1.0, 0.90, 0.76), 3.2, toward=(0, 3, 0), angle=0.12)
    im, a, z = render(name)
    x, y = uv(); d = np.hypot((x - 0.24) * 0.75, y - 0.14); sky = np.array([0.86, 0.90, 0.92]) * (0.8 + 1.2 * np.exp(-d * 4))[..., None] * np.array([1.08, 1.0, 0.90])
    fc = sky * np.array([0.84, 0.90, 0.95]); low = 0.35 * np.exp(-((y - 0.60) / 0.09) ** 2) * (0.7 + 0.35 * noise2(3, 5)) * np.clip(z / 14, 0, 1)
    out = fog(im, a, z, sky, fc, 0.017, np.clip(low, 0, 0.8)); out += rays(sky * (1 - a[..., None]), (0.24, 0.10), 0.12)
    finish(name, out, 0.95, 0.06, contrast=1.08)

def biolume_forest(name):
    """Rừng phát sáng ban đêm, ánh xanh lam ngọc hắt từ nấm khổng lồ bên trái."""
    reset(8); camera(0.5); world((0.05, 0.09, 0.20), 0.35)
    zf = lambda x, y: gz(x, y, 0.20, 9, 1.1)
    ground(surface('soil', (0.02, 0.025, 0.025), (0.06, 0.08, 0.06), 3, 0.7, 0.6, moss=(0.02, 0.09, 0.06), spec=0.5), 0.20, 9, path=1.1)
    bark = surface('bark', (0.04, 0.035, 0.04), (0.14, 0.12, 0.13), 5, 1.0, 0.7, moss=(0.02, 0.09, 0.06), stretch=(1, 1, 0.2), spec=0.4)
    lf = foliage('leaf', (0.02, 0.10, 0.09), (0.05, 0.18, 0.14), 0.5)
    T = [tree(bark, lf, s, 12, 0.42, 0.34, leafn=70000, leafsize=0.085, bend=0.09) for s in (11, 12, 13)]
    forest(T, zf, 44, 24, (9, 45), lambda y: 2.1 + y * 0.03, 10, near=[(-3.3, 7.6, 0, 1.25), (3.0, 7.0, 1, 1.15), (5, 10.5, 2, 1.2)])
    fe = [fern(foliage('fern', (0.02, 0.12, 0.10), (0.05, 0.22, 0.17)), s) for s in (1, 2, 3)]; scatter(fe, 800, zf, y=(1.8, 24), s=(0.5, 1.2), keep=clear(1.15), seed=12)
    g = [blades(foliage('grass', (0.02, 0.11, 0.09), (0.05, 0.19, 0.14)), s, 80, 0.2) for s in range(3)]; scatter(g, 4500, zf, y=(1.2, 18), s=(0.6, 1.4), keep=clear(0.45))
    stem = glow('stem', (0.10, 0.35, 0.48), 0.35)
    caps = [glowcap('c1', (0.02, 0.45, 0.95), 2.6), glowcap('c2', (0.03, 0.80, 0.55), 2.3), glowcap('c3', (0.34, 0.14, 0.95), 2.8)]
    M = [mushroom(caps[i % 3], stem, i) for i in range(6)]; rs = np.random.RandomState(4)
    big = [(-1.75, 4.6, 1.25, 0), (-2.35, 5.3, 1.7, 1), (-1.35, 5.4, 0.7, 2), (2.15, 5.8, 1.05, 4), (2.6, 6.8, 1.5, 0), (-3.3, 9, 2.2, 3), (3.9, 11, 2.3, 1), (-1.6, 11, 1.2, 5), (1.7, 13, 1.3, 2)]
    for x, y, s, k in big: plant(M[k], (x, y, float(zf(x, y))), rs.uniform(0, 6.28), s)
    for _ in range(330):
        y = 2.2 + 26 * rs.uniform() ** 1.5; x = rs.uniform(-1, 1) * (1.2 + y * 0.55)
        if abs(x) > 0.75: plant(M[rs.randint(6)], (x, y, float(zf(x, y))), rs.uniform(0, 6.28), rs.uniform(0.10, 0.34))
    for i, c in enumerate(caps):
        q = np.random.RandomState(70 + i); cen = np.column_stack([q.normal(0, 0.2, 30), q.normal(0, 0.2, 30), q.uniform(0.05, 0.4, 30)]); m = mesh('dots', *leaves(cen, 0.005, 60, 0.02, q), c, link=False)
        scatter([m], 260, zf, y=(2, 22), keep=clear(0.8), seed=80 + i)
    light('AREA', (-5, 8, 5), (0.15, 0.75, 1.0), 160, 3, toward=(0, 4, 0)); light('AREA', (5, 12, 7), (0.45, 0.35, 1.0), 140, 4, toward=(0, 6, 0))
    im, a, z = render(name); x, y = uv(); d = np.hypot((x - 0.36) * 0.75, y - 0.42)
    fc = np.array([0.035, 0.17, 0.24]) * (0.45 + 1.7 * np.exp(-d * 4))[..., None]; sky = fc * 1.1 + 0.02
    out = fog(im, a, z, sky, fc, 0.030, np.clip(0.28 * np.exp(-((y - 0.60) / 0.08) ** 2) * (0.7 + 0.4 * noise2(6, 5)) * np.clip(z / 12, 0, 1), 0, 0.7))
    finish(name, out, 1.35, 0.20, 0.45)

def backdrop_mountains(layers, haze):
    """Dãy núi xa nhiều lớp, mờ dần; trả về (mặt nạ, màu) để vẽ sau cảnh 3D."""
    x, y = uv(); out = []
    for base, amp, seed, col in layers:
        ridge = base - amp * (0.55 + 0.45 * fbm(x * 0.9, x * 0, seed, 8, 5.0)); m = np.clip((y - ridge) * H / 2.0, 0, 1)
        tex = 1 + 0.35 * fbm(x * 1.2 + y * 0.6, y * 1.6, seed + 5, 7, 14.0); h = np.clip((y - ridge) / 0.16, 0, 1)
        out.append((m, np.array(col) * tex[..., None] * (1 - h[..., None]) + np.array(haze) * h[..., None]))
    return out

def moonlit_lake(name):
    """Hồ dưới trăng, trăng bạc ở trên bên trái."""
    reset(9); camera(0.0, 1.55); MX, MY = 0.27, 0.17
    k = math.tan(VFOV / 2); world((0.03, 0.055, 0.12), 0.6)
    # Trời và núi vẽ trước, đặt thành tấm phát sáng ở xa để mặt hồ phản chiếu đúng.
    x, y = uv(); sky = sky_gradient([(0, (0.010, 0.022, 0.065)), (0.30, (0.022, 0.05, 0.13)), (0.5, (0.075, 0.125, 0.22)), (1, (0.075, 0.125, 0.22))]) + 0.30 * stars(1300)
    cl = np.clip(noise2(21, 5, 7) * np.exp(-((y - 0.27) / 0.12) ** 2) + 0.05, 0, 1); d = np.hypot((x - MX) * 0.75, y - MY)
    sky = moon(sky, MX, MY, 0.043, (0.86, 0.93, 1.0), 1.9); sky = sky * (1 - 0.5 * cl[..., None]) + cl[..., None] * np.array([0.30, 0.38, 0.52]) * (0.18 + 0.9 * np.exp(-d * 5))[..., None]
    for m, c in backdrop_mountains([(0.46, 0.15, 3, (0.040, 0.062, 0.11)), (0.485, 0.09, 8, (0.020, 0.034, 0.064)), (0.498, 0.035, 14, (0.007, 0.013, 0.026))], (0.07, 0.115, 0.19)): sky = sky * (1 - m[..., None]) + c * m[..., None]
    im_ = bpy.data.images.new('sky', W, H, float_buffer=True); im_.colorspace_settings.name = 'Non-Color'
    im_.pixels.foreach_set(np.dstack([sky, np.ones((H, W))])[::-1].astype(np.float32).ravel()); im_.pack(); D = 400; hh = D * k; hw = hh * W / H
    def b(nt):
        t = nt.nodes.new('ShaderNodeTexImage'); t.image = im_; t.extension = 'EXTEND'; return N(nt, 'Emission', Color=t.outputs[0], Strength=1.0).outputs[0]
    p = mesh('sky', [(-hw, D, 1.55 - hh), (hw, D, 1.55 - hh), (hw, D, 1.55 + hh), (-hw, D, 1.55 + hh)], [[0, 1, 2, 3]], mat('sky', b), False); l = p.data.uv_layers.new(); l.data.foreach_set('uv', [0, 0, 1, 0, 1, 1, 0, 1])
    mesh('water', [(-500, 2, 0), (500, 2, 0), (500, 399, 0), (-500, 399, 0)], [[0, 1, 2, 3]], water('water', (0.004, 0.010, 0.02), 0.11, 1.1), False)
    zf = lambda x_, y_: gz(x_, y_, 0.10, 4) + 0.32 - 0.095 * np.asarray(y_) + 0.055 * np.abs(x_)
    n = 260; X, Y = np.meshgrid(np.linspace(-9, 9, n), np.linspace(0.3, 11, n)); i = np.arange(n * n).reshape(n, n)
    mesh('bank', np.stack([X, Y, zf(X, Y)], -1).reshape(-1, 3), np.stack([i[:-1, :-1], i[:-1, 1:], i[1:, 1:], i[1:, :-1]], -1).reshape(-1, 4), surface('bank', (0.03, 0.03, 0.028), (0.10, 0.10, 0.09), 4, 0.8, 0.55, moss=(0.035, 0.05, 0.03), spec=0.5))
    st = surface('stone', (0.05, 0.05, 0.055), (0.20, 0.20, 0.21), 3, 0.8, 0.45, spec=0.5); R = [rock(st, s, 0.6) for s in (1, 2, 3)]; rs = np.random.RandomState(5)
    for _ in range(120):
        yy = rs.uniform(2.3, 8.5); xx = rs.normal(0, 2.6); s = rs.uniform(0.04, 0.16) * (2.4 if rs.uniform() < 0.12 and abs(xx) > 1.2 else 1); obj(R[rs.randint(3)], (xx, yy, max(float(zf(xx, yy)), -0.05)), (0, 0, rs.uniform(0, 6)), s)
    gm = foliage('reed', (0.05, 0.08, 0.045), (0.13, 0.16, 0.08)); g = [blades(gm, s, 90, 0.3) for s in range(3)]; rd = [blades(gm, s, 34, 1.25, 0.010, 0.22, 0.35) for s in range(3)]
    wet = lambda x_, y_, r: abs(x_) > 0.5 + 0.5 * r.uniform() and zf(x_, y_) > 0.02
    scatter(g, 2600, zf, y=(1.2, 7), keep=wet); scatter(rd, 420, zf, y=(3, 9), s=(0.6, 1.1), keep=lambda x_, y_, r: abs(x_) > 1.35 + 0.6 * r.uniform() and zf(x_, y_) > -0.25, seed=6)
    # Một cành cây khô và hàng cây tối ở mép phải làm khung hình.
    T = tree(surface('bark', (0.03, 0.025, 0.022), (0.10, 0.085, 0.075), 6, 0.9, stretch=(1, 1, 0.2)), foliage('wl', (0.03, 0.05, 0.03), (0.07, 0.10, 0.05)), 21, 8, 0.24, 0.25, leafn=42000, leafsize=0.055, bend=0.10, upward=0.1); plant(T, (3.3, 6.6, 0.1), 1.0, 1.0)
    light('SUN', (-9.6 * 0.75, 26, 11), (0.62, 0.78, 1.0), 1.6, toward=(0, 0, 0), angle=0.02)
    im, a, z = render(name); out = over(im, a, sky); mist = np.clip(0.55 * np.exp(-((y - 0.508) / 0.022) ** 2) * (0.75 + 0.35 * noise2(9, 6)), 0, 0.8)[..., None] * np.clip((z - 20) / 60, 0, 1)[..., None]
    out = out * (1 - mist) + np.array([0.11, 0.17, 0.27]) * mist; finish(name, out, 2.1, 0.16, 0.35)

def starry_ruin(name):
    """Phế tích dưới dải Ngân Hà; trăng khuất hắt xanh từ bên phải, đèn lồng ấm hai bên."""
    reset(12); camera(3.0, 1.5); world((0.05, 0.07, 0.15), 0.55)
    zf = lambda x, y: gz(x, y, 0.06, 4, 1.6)
    ground(surface('soil', (0.05, 0.045, 0.035), (0.14, 0.125, 0.10), 3, 0.6, moss=(0.05, 0.07, 0.03)), 0.06, 4, path=1.6)
    st = surface('stone', (0.16, 0.145, 0.12), (0.40, 0.37, 0.32), 2.2, 0.8, 0.85, moss=(0.06, 0.08, 0.035)); rs = np.random.RandomState(3)
    def block(c, d, rot=0.0):
        """Khối đá có cạnh sứt mẻ."""
        n = 7; u = np.linspace(-1, 1, n); V, F = [], []
        for ax in range(3):
            for sg in (-1, 1):
                A, B = np.meshgrid(u, u); q = np.zeros((n, n, 3)); q[..., ax] = sg; q[..., (ax + 1) % 3] = A; q[..., (ax + 2) % 3] = B; o = len(V) * n * n; V.append(q.reshape(-1, 3)); i = np.arange(n * n).reshape(n, n) + o; F.append(np.stack([i[:-1, :-1], i[:-1, 1:], i[1:, 1:], i[1:, :-1]], -1).reshape(-1, 4))
        v = np.concatenate(V); k = (np.abs(v) ** 9).sum(1) ** (1 / 9); v = v / k[:, None]; v = v * (1 + 0.02 * fbm(v[:, 0] * 2 + c[0] * 3, v[:, 1] * 2 + v[:, 2] * 1.3 + c[2] * 5, rs.randint(999), 4, 2.5))[:, None] * np.array(d) / 2
        ca, sa = math.cos(rot), math.sin(rot); v = np.column_stack([v[:, 0] * ca - v[:, 2] * sa, v[:, 1], v[:, 0] * sa + v[:, 2] * ca]); return v + np.array(c), np.concatenate(F)
    def column(x, y, h, r=0.30, top=True):
        z0 = float(zf(x, y)); p = [block((x, y, z0 + 0.10), (r * 3.1, r * 3.1, 0.32)), block((x, y, z0 + 0.34), (r * 2.6, r * 2.6, 0.20))]; zc = z0 + 0.42
        while zc < z0 + h:
            hh = rs.uniform(0.55, 0.8); th = np.linspace(0, 6.283, 48, endpoint=False); ox, oy = rs.normal(0, 0.008, 2); t = np.array([0, 0.03, 0.97, 1.0]); rr = np.array([0.955, 1, 1, 0.955]) * r * (1 - 0.03 * (zc - z0))
            v = np.array([[x + ox + q * (1 - 0.055 * abs(math.sin(8 * a))) * math.cos(a), y + oy + q * (1 - 0.055 * abs(math.sin(8 * a))) * math.sin(a), zc + hh * s] for s, q in zip(t, rr) for a in th]); i = np.arange(len(v)).reshape(4, 48); j = np.roll(i, -1, 1); p.append((v, np.stack([i[:-1], j[:-1], j[1:], i[1:]], -1).reshape(-1, 4))); zc += hh
        if top: p += [block((x, y, zc + 0.08), (r * 2.5, r * 2.5, 0.18)), block((x, y, zc + 0.26), (r * 3.0, r * 3.0, 0.2))]
        return p, zc + 0.36
    parts = []
    for y, hl, hr in ((6.2, 3.5, 3.5), (9.4, 3.5, 2.0), (12.6, 2.3, 3.5), (15.8, 3.5, 3.5)):
        for x, h in ((-2.35, hl), (2.35, hr)): p, zt = column(x, y, h, top=h > 3); parts += p
    def arch(y, zc, R, w, d, a0=0.0, a1=math.pi, n=17):
        q = []
        for i in range(n):
            a = (i + 0.5) / n * math.pi
            if a0 <= a <= a1: q.append(block((R * math.cos(a), y, zc + R * math.sin(a)), (w, d, R * math.pi / n * 1.09), a))
        return q
    zt = 4.05; parts += arch(6.2, zt + 0.1, 2.35, 0.50, 0.62, 0.0, 2.1) + arch(15.8, zt + 0.1, 2.35, 0.50, 0.62)
    for r0 in range(7):  # tường cuối có cửa vòm
        for k in range(-9, 10):
            x = k * 0.85 + (r0 % 2) * 0.42
            if abs(x) > 1.7 and r0 < 6.5 - 0.30 * abs(x) + rs.normal(0, 0.8): parts.append(block((x, 20 + rs.normal(0, 0.03), 0.3 + r0 * 0.56), (0.84, 0.7, 0.55)))
    parts += arch(20, 2.4, 1.7, 0.5, 0.75)
    for i in range(70):
        x = rs.uniform(-1, 1) * 6; y = rs.uniform(4.5, 17)
        if abs(x) > 1.5: s = rs.uniform(0.12, 0.42); parts.append(block((x, y, float(zf(x, y)) + s * 0.2), (s * rs.uniform(1, 2), s * 1.2, s), rs.uniform(-0.5, 0.5)))
    for iy in range(26):  # lối lát đá
        for ix in range(-2, 3): parts.append(block((ix * 0.62 + (iy % 2) * 0.2 + rs.normal(0, 0.02), 1.6 + iy * 0.66, -0.115 + rs.normal(0, 0.012)), (0.59, 0.62, 0.14), rs.normal(0, 0.015)))
    mesh('ruin', *merge(parts), st)
    gm = foliage('grass', (0.05, 0.085, 0.035), (0.13, 0.17, 0.07)); scatter([blades(gm, s, 90, 0.26) for s in range(3)], 4200, zf, y=(1.4, 24), s=(0.5, 1.3), keep=clear(1.55))
    iv = foliage('ivy', (0.03, 0.07, 0.025), (0.08, 0.14, 0.045)); cen = []
    for x, y in ((-2.35, 6.2), (2.35, 6.2), (-2.35, 9.4), (2.35, 15.8)):
        a = rs.uniform(0, 6.28)
        for t in np.linspace(0, 1, 60): cen += [(x + 0.33 * math.cos(a + t * 5), y + 0.33 * math.sin(a + t * 5), 0.3 + t * 3.6)] * (1 if t > 0.5 else 2)
    mesh('ivy', *leaves(np.array(cen), 0.09, 9000, 0.10, rs, 0.9), iv, False)
    lamp = glow('lamp', (1.0, 0.56, 0.20), 30); iron = surface('iron', (0.02, 0.02, 0.02), (0.05, 0.045, 0.04), 9, 0.3, 0.5)
    for x, y in ((-1.62, 5.4), (1.75, 7.6), (-1.55, 10.5), (1.6, 13.5)):
        z0 = float(zf(x, y)); mesh('lamp', *block((x, y, z0 + 0.20), (0.12, 0.12, 0.20)), lamp); mesh('cap', *merge([block((x, y, z0 + 0.34), (0.22, 0.22, 0.05)), block((x, y, z0 + 0.05), (0.22, 0.22, 0.07))] + [block((x + i * 0.085, y + j * 0.085, z0 + 0.19), (0.018, 0.018, 0.28)) for i in (-1, 1) for j in (-1, 1)]), iron)
        light('POINT', (x, y - 0.02, z0 + 0.42), (1.0, 0.58, 0.24), 26, 0.08)
    light('SUN', (14, 15, 17), (0.60, 0.74, 1.0), 1.5, toward=(0, 6, 0), angle=0.02)
    im, a, z = render(name); x, y = uv()
    t = (x - 0.62) * 0.80 + (y - 0.25) * 0.42; band = np.exp(-(t / 0.15) ** 2); n1 = noise2(31, 5, 8); n2 = noise2(37, 9, 8)
    dust = np.clip(0.5 + 0.8 * n2, 0, 1) * np.exp(-((t + 0.02) / 0.055) ** 2)
    sky = sky_gradient([(0, (0.010, 0.016, 0.050)), (0.45, (0.035, 0.050, 0.115)), (0.62, (0.10, 0.095, 0.13)), (1, (0.10, 0.09, 0.12))]) + 0.42 * stars(5200, 5, (0.86, -0.1, 0.42, 0.62))
    sky += (band * np.clip(0.55 + 0.45 * n1, 0, 2))[..., None] * np.array([0.13, 0.12, 0.17]) + (band ** 3 * np.clip(0.5 + 0.6 * n2, 0, 2))[..., None] * np.array([0.13, 0.085, 0.10]); sky *= (1 - 0.62 * dust)[..., None]
    out = fog(im, a, z, sky, (0.07, 0.075, 0.12), 0.010); finish(name, out, 2.0, 0.22, 0.35)

def blossom_sunset(name):
    """Đồng hoa đào lúc hoàng hôn, mặt trời thấp bên trái phía sau."""
    reset(15); camera(1.0); world((0.52, 0.46, 0.62), 0.55)
    zf = lambda x, y: gz(x, y, 0.20, 5, 1.3)
    ground(surface('soil', (0.07, 0.06, 0.025), (0.16, 0.16, 0.05), 2, 0.5, moss=(0.10, 0.14, 0.03)), 0.20, 5, size=110, path=1.3)
    bark = surface('bark', (0.045, 0.028, 0.025), (0.15, 0.095, 0.08), 7, 1.0, stretch=(1, 1, 0.4)); pk = foliage('petal', (0.80, 0.30, 0.42), (0.95, 0.68, 0.74), 0.5)
    T = [tree(bark, pk, s, 5.6, 0.20, 0.28, leafn=110000, leafsize=0.045, spread=0.22, bend=0.10, upward=0.45) for s in (31, 32, 33)]
    forest(T, zf, 30, 30, (10, 60), lambda y: 2.8 + y * 0.10, 4, (0.8, 1.2), near=[(-2.9, 6.6, 0, 1.15), (3.2, 7.8, 1, 1.2), (-4.4, 11, 2, 1.1), (4.6, 12.5, 0, 1.1)])
    gm = foliage('grass', (0.12, 0.16, 0.03), (0.30, 0.28, 0.07)); scatter([blades(gm, s, 110, 0.28) for s in range(4)], 9500, zf, y=(1.2, 32), s=(0.6, 1.5), keep=lambda x, y, r: abs(x) > 0.35 + 0.45 * r.uniform())
    rs = np.random.RandomState(6); cen = np.column_stack([rs.normal(0, 0.11, 16), rs.normal(0, 0.11, 16), rs.uniform(0.18, 0.34, 16)])
    fl = [mesh('fl', *leaves(cen, 0.012, 130, 0.035, rs, -0.4), foliage('p%d' % i, *c), link=False) for i, c in enumerate([((0.95, 0.60, 0.70), (1, 0.85, 0.88)), ((0.98, 0.92, 0.85), (1, 0.80, 0.45))])]
    scatter(fl, 1700, zf, y=(1.8, 26), keep=clear(0.9), seed=21)
    fp = np.column_stack([rs.normal(0, 3.5, 7000), 1.2 + 17 * rs.uniform(size=7000) ** 1.3]); v, f = leaves(np.array([[0, 0, 0.0]]), 0.0, 7000, 0.03, rs); mesh('fallen', v + np.repeat(np.column_stack([fp, zf(fp[:, 0], fp[:, 1]) + 0.02]), 4, 0), f, pk, False)
    light('SUN', (-13, 34, 9), (1.0, 0.56, 0.30), 9, toward=(0, 3, 0), angle=0.03)
    im, a, z = render(name); x, y = uv(); SX, SY = 0.22, 0.33; d = np.hypot((x - SX) * 0.75, y - SY)
    sky = sky_gradient([(0, (0.20, 0.24, 0.48)), (0.22, (0.50, 0.40, 0.58)), (0.38, (1.0, 0.58, 0.46)), (0.48, (1.25, 0.78, 0.45)), (1, (1.2, 0.75, 0.45))])
    cl = np.clip(noise2(12, 4, 7) * 1.1 - 0.1, 0, 1) * np.exp(-((y - 0.22) / 0.15) ** 2); sky = sky * (1 - 0.5 * cl[..., None]) + cl[..., None] * np.array([1.3, 0.62, 0.52]) * 0.55
    sky += np.array([1.0, 0.66, 0.34]) * (5 * np.exp(-(d / 0.030) ** 4) + 1.4 * np.exp(-d * 7))[..., None]
    for m, c in backdrop_mountains([(0.475, 0.05, 5, (0.52, 0.36, 0.44)), (0.495, 0.03, 9, (0.36, 0.25, 0.31))], (0.95, 0.60, 0.46)): sky = sky * (1 - m[..., None]) + c * m[..., None]
    out = fog(im, a, z, sky, np.array([1.0, 0.60, 0.42]) * (0.42 + 0.9 * np.exp(-d * 3.5))[..., None], 0.011); out += rays(np.maximum(sky - 1, 0) * (1 - a[..., None]), (SX, SY), 0.35); finish(name, out, 0.80, 0.14)

SCENES = {f.__name__: f for f in (fairy_glade, moonlit_lake, biolume_forest, starry_ruin, misty_forest, blossom_sunset)}
