"""Dựng các phông nền có sẵn của AuraCam bằng Blender (pip install bpy pillow numpy).

  python render_scenes.py <tên cảnh|all> <thư mục ra> [cao=2048] [mẫu=64]

Mỗi cảnh ra một ảnh .webp. Vị trí nguồn sáng trong cảnh là do file này đặt,
nên số liệu hướng sáng trong assets/scenes/*/pack.json khớp với ảnh.
"""
import math, sys, os, random
import numpy as np
import bpy
from PIL import Image, ImageFilter

NAME = sys.argv[1]; OUT = sys.argv[2]
H = int(sys.argv[3]) if len(sys.argv) > 3 else 2048
SPP = int(sys.argv[4]) if len(sys.argv) > 4 else 64
W = H * 3 // 4
VFOV = math.radians(46)

# ---------- tiện ích ----------
def reset(seed):
    bpy.ops.wm.read_factory_settings(use_empty=True)
    random.seed(seed); np.random.seed(seed)
    s = bpy.context.scene
    s.render.engine = 'CYCLES'; s.cycles.device = 'CPU'
    s.cycles.samples = SPP; s.cycles.use_denoising = True
    s.cycles.use_adaptive_sampling = True; s.cycles.adaptive_threshold = 0.03
    s.cycles.max_bounces = 5; s.cycles.diffuse_bounces = 2; s.cycles.transmission_bounces = 3
    s.cycles.sample_clamp_indirect = 3; s.cycles.caustics_reflective = False; s.cycles.caustics_refractive = False
    s.render.resolution_x, s.render.resolution_y = W, H
    s.render.film_transparent = True
    s.render.image_settings.file_format = 'OPEN_EXR'
    s.view_settings.view_transform = 'Raw'
    w = bpy.data.worlds.new('w'); s.world = w; w.use_nodes = True
    return s

def world(color, strength):
    nt = bpy.context.scene.world.node_tree
    bg = nt.nodes.get('Background') or nt.nodes.new('ShaderNodeBackground')
    out = next((n for n in nt.nodes if n.type == 'OUTPUT_WORLD'), None) or nt.nodes.new('ShaderNodeOutputWorld')
    nt.links.new(bg.outputs[0], out.inputs[0])
    bg.inputs[0].default_value = (*color, 1); bg.inputs[1].default_value = strength

def camera(pitch=0.0, z=1.5):
    c = bpy.data.cameras.new('c'); o = bpy.data.objects.new('c', c)
    c.sensor_fit = 'VERTICAL'; c.angle = VFOV; c.clip_end = 2000
    o.location = (0, 0, z); o.rotation_euler = (math.pi / 2 + math.radians(pitch), 0, 0)
    bpy.context.collection.objects.link(o); bpy.context.scene.camera = o
    return o

def mesh(name, v, f, mat=None, smooth=True, link=True):
    m = bpy.data.meshes.new(name)
    v = np.asarray(v, np.float32); f = np.asarray(f, np.int32)
    m.vertices.add(len(v)); m.vertices.foreach_set('co', v.ravel())
    k = f.shape[1]
    m.loops.add(f.size); m.loops.foreach_set('vertex_index', f.ravel())
    m.polygons.add(len(f)); m.polygons.foreach_set('loop_start', np.arange(len(f), dtype=np.int32) * k)
    m.update(calc_edges=True); m.validate()
    m.polygons.foreach_set('use_smooth', np.full(len(m.polygons), smooth))
    if mat: m.materials.append(mat)
    return obj(m) if link else m

def obj(m, loc=(0, 0, 0), rot=(0, 0, 0), s=1.0):
    o = bpy.data.objects.new(m.name, m); o.location = loc; o.rotation_euler = rot
    o.scale = (s, s, s) if np.isscalar(s) else s
    bpy.context.collection.objects.link(o); return o

def light(kind, loc, color, power, size=1.0, toward=None, angle=0.01):
    l = bpy.data.lights.new('l', kind); l.color = color; l.energy = power
    if kind == 'SUN': l.angle = angle
    elif kind == 'AREA': l.size = size
    else: l.shadow_soft_size = size
    o = bpy.data.objects.new('l', l); o.location = loc
    if toward is not None:
        import mathutils
        d = mathutils.Vector(toward) - mathutils.Vector(loc); o.rotation_euler = d.to_track_quat('-Z', 'Y').to_euler()
    bpy.context.collection.objects.link(o); return o

# ---------- vật liệu ----------
def mat(name, build):
    m = bpy.data.materials.new(name); m.use_nodes = True
    nt = m.node_tree; nt.nodes.clear(); out = nt.nodes.new('ShaderNodeOutputMaterial')
    nt.links.new(build(nt), out.inputs[0]); return m

def N(nt, kind, **inp):
    n = nt.nodes.new('ShaderNode' + kind)
    for k, v in inp.items():
        key = k.replace('_', ' ')
        if hasattr(v, 'is_output'): nt.links.new(v, n.inputs[key])
        else: n.inputs[key].default_value = (*v, 1) if isinstance(v, tuple) and len(v) == 3 and n.inputs[key].type == 'RGBA' else v
    return n

def ramp(nt, fac, stops):
    r = nt.nodes.new('ShaderNodeValToRGB'); e = r.color_ramp.elements
    while len(e) < len(stops): e.new(0.5)
    for el, (p, c) in zip(e, stops): el.position = p; el.color = (*c, 1)
    nt.links.new(fac, r.inputs[0]); return r.outputs[0]

def surface(name, c1, c2, scale=3.0, bump=0.4, rough=0.9, moss=None, stretch=(1, 1, 1), spec=0.25):
    """Bề mặt loang hai màu có gồ ghề; moss là màu rêu phủ mặt hướng lên."""
    def b(nt):
        tc = nt.nodes.new('ShaderNodeNewGeometry')
        mp = nt.nodes.new('ShaderNodeMapping'); mp.inputs['Scale'].default_value = stretch
        nt.links.new(tc.outputs['Position'], mp.inputs[0])
        n = N(nt, 'TexNoise', Vector=mp.outputs[0], Scale=scale, Detail=9.0, Roughness=0.65)
        col = ramp(nt, n.outputs[0], [(0.3, c1), (0.7, c2)])
        if moss:
            sep = nt.nodes.new('ShaderNodeSeparateXYZ'); nt.links.new(tc.outputs['Normal'], sep.inputs[0])
            n2 = N(nt, 'TexNoise', Vector=tc.outputs['Position'], Scale=1.7, Detail=6.0)
            add = nt.nodes.new('ShaderNodeMath'); add.operation = 'MULTIPLY_ADD'
            nt.links.new(sep.outputs[2], add.inputs[0]); add.inputs[1].default_value = 0.35; nt.links.new(n2.outputs[0], add.inputs[2])
            f = ramp(nt, add.outputs[0], [(0.5, (0, 0, 0)), (0.66, (1, 1, 1))])
            mx = nt.nodes.new('ShaderNodeMixRGB'); nt.links.new(f, mx.inputs[0]); nt.links.new(col, mx.inputs[1]); mx.inputs[2].default_value = (*moss, 1)
            col = mx.outputs[0]
        bp = N(nt, 'Bump', Height=n.outputs[0], Strength=bump, Distance=0.12)
        return N(nt, 'BsdfPrincipled', Base_Color=col, Roughness=rough, Specular_IOR_Level=spec, Normal=bp.outputs[0]).outputs[0]
    return mat(name, b)

def foliage(name, c1, c2, trans=0.5):
    """Lá mỏng cho ánh sáng xuyên qua, mỗi lá một sắc."""
    def b(nt):
        g = nt.nodes.new('ShaderNodeNewGeometry')
        col = ramp(nt, g.outputs['Random Per Island'], [(0.0, c1), (1.0, c2)])
        d = N(nt, 'BsdfDiffuse', Color=col); t = N(nt, 'BsdfTranslucent', Color=col)
        m = nt.nodes.new('ShaderNodeMixShader'); m.inputs[0].default_value = trans
        nt.links.new(d.outputs[0], m.inputs[1]); nt.links.new(t.outputs[0], m.inputs[2]); return m.outputs[0]
    return mat(name, b)

def glow(name, color, power):
    return mat(name, lambda nt: N(nt, 'Emission', Color=color, Strength=power).outputs[0])

def glowcap(name, color, power):
    """Mũ nấm phát sáng: viền và các đốm sáng hơn, đỉnh tối hơn để còn thấy khối."""
    def b(nt):
        g = nt.nodes.new('ShaderNodeNewGeometry'); tc = nt.nodes.new('ShaderNodeTexCoord')
        v = N(nt, 'TexVoronoi', Vector=tc.outputs['Object'], Scale=7.0); spots = ramp(nt, v.outputs['Distance'], [(0.16, (1, 1, 1)), (0.30, (0.22, 0.22, 0.22))])
        lw = N(nt, 'LayerWeight', Blend=0.35); rim = ramp(nt, lw.outputs['Facing'], [(0.0, (0.30, 0.30, 0.30)), (1.0, (1, 1, 1))])
        mx = nt.nodes.new('ShaderNodeMixRGB'); mx.blend_type = 'ADD'; mx.inputs[0].default_value = 0.7; nt.links.new(spots, mx.inputs[1]); nt.links.new(rim, mx.inputs[2])
        cm = nt.nodes.new('ShaderNodeMixRGB'); cm.blend_type = 'MULTIPLY'; cm.inputs[0].default_value = 1; cm.inputs[1].default_value = (*color, 1); nt.links.new(mx.outputs[0], cm.inputs[2])
        return N(nt, 'Emission', Color=cm.outputs[0], Strength=power).outputs[0]
    return mat(name, b)

def water(name, tint, bump=0.05, scale=1.2):
    def b(nt):
        tc = nt.nodes.new('ShaderNodeNewGeometry'); mp = nt.nodes.new('ShaderNodeMapping'); mp.inputs['Scale'].default_value = (1, 2.2, 1)
        nt.links.new(tc.outputs['Position'], mp.inputs[0])
        n = N(nt, 'TexNoise', Vector=mp.outputs[0], Scale=scale, Detail=5.0)
        bp = N(nt, 'Bump', Height=n.outputs[0], Strength=bump, Distance=0.3)
        return N(nt, 'BsdfPrincipled', Base_Color=tint, Roughness=0.03, Specular_IOR_Level=0.6, Normal=bp.outputs[0]).outputs[0]
    return mat(name, b)

# ---------- hình khối ----------
def fbm(x, y, seed=0, octaves=5, f=1.0):
    r = np.random.RandomState(seed); out = np.zeros_like(x, dtype=np.float64); a = 1.0
    for _ in range(octaves):
        for _ in range(3):
            t = r.uniform(0, 2 * math.pi); p = r.uniform(0, 6.28)
            out += a / 3 * np.sin((x * math.cos(t) + y * math.sin(t)) * f + p + 1.3 * np.sin((y * math.cos(t) - x * math.sin(t)) * f * 0.7 + p))
        a *= 0.5; f *= 2.03
    return out

def height(x, y, amp, seed): return amp * fbm(x, y, seed, 5, 0.35)

def ground(m, amp=0.25, seed=1, size=70, n=420, path=0.0, far=0.0):
    u = np.linspace(-1, 1, n); xs = np.sign(u) * np.abs(u) ** 1.7 * size; ys = np.linspace(0, 1, n) ** 1.7 * size * 1.6 + 0.3
    X, Y = np.meshgrid(xs, ys); Z = gz(X, Y, amp, seed, path, far)
    v = np.stack([X, Y, Z], -1).reshape(-1, 3); i = np.arange(n * n).reshape(n, n)
    return mesh('ground', v, np.stack([i[:-1, :-1], i[:-1, 1:], i[1:, 1:], i[1:, :-1]], -1).reshape(-1, 4), m)

def gz(x, y, amp, seed, path=0.0, far=0.0):
    x = np.asarray(x, float); y = np.asarray(y, float)
    z = height(x, y, amp, seed)
    if path: z = z * (1 - np.exp(-(x / path) ** 2)) - 0.10 * np.exp(-(x / path) ** 2)
    return z + far * np.maximum(y - 12, 0) ** 1.2 * 0.02

def tube(points, radii, sides=10, rough=0.0, seed=0):
    """Ống đi theo đường gấp khúc; rough làm thân cây gồ ghề."""
    P = np.asarray(points, float); R = np.asarray(radii, float); n = len(P)
    T = np.gradient(P, axis=0); T /= np.linalg.norm(T, axis=1, keepdims=True) + 1e-9
    up = np.array([1.0, 0.13, 0.0]); A = np.cross(T, up); A /= np.linalg.norm(A, axis=1, keepdims=True) + 1e-9; B = np.cross(T, A)
    th = np.linspace(0, 2 * math.pi, sides, endpoint=False)
    rr = R[:, None] * np.ones(sides)
    if rough:
        ph = np.random.RandomState(seed).uniform(0, 6.28, 4); s = np.linspace(0, 1, n)[:, None]
        rr = rr * (1 + rough * (0.5 * np.sin(5 * th + ph[0] + 3 * s) + 0.3 * np.sin(9 * th + ph[1] - 5 * s) + 0.3 * np.sin(3 * th + ph[2] + 20 * s)))
    v = P[:, None] + rr[..., None] * (np.cos(th)[None, :, None] * A[:, None] + np.sin(th)[None, :, None] * B[:, None])
    i = np.arange(n * sides).reshape(n, sides); j = np.roll(i, -1, 1)
    return v.reshape(-1, 3), np.stack([i[:-1], j[:-1], j[1:], i[1:]], -1).reshape(-1, 4)

def merge(parts):
    V, F, o = [], [], 0
    for v, f in parts: V.append(v); F.append(f + o); o += len(v)
    return np.concatenate(V), np.concatenate(F)

def leaves(centers, spread, count, size, rs, droop=0.3):
    c = centers[rs.randint(len(centers), size=count)] + rs.normal(0, spread, (count, 3)) * np.array([1, 1, 0.7])
    a = rs.normal(size=(count, 3)); a[:, 2] -= droop; a /= np.linalg.norm(a, axis=1, keepdims=True)
    b = np.cross(a, rs.normal(size=(count, 3))); b /= np.linalg.norm(b, axis=1, keepdims=True) + 1e-9; up = np.cross(a, b)
    s = size * rs.uniform(0.6, 1.3, (count, 1))
    v = np.stack([c, c + s * (0.45 * a + 0.28 * b + 0.06 * up), c + s * a, c + s * (0.45 * a - 0.28 * b + 0.06 * up)], 1).reshape(-1, 3)
    i = np.arange(count) * 4
    return v, np.stack([i, i + 1, i + 2, i + 3], 1)

def tree(bark, leaf, seed, h=12.0, r=0.35, first=0.35, levels=3, leafn=22000, leafsize=0.13, spread=0.4, bend=0.05, upward=0.5, roots=True):
    """Cây đệ quy: trả về (mesh thân, mesh lá) để nhân bản."""
    rs = np.random.RandomState(seed); parts = []; tips = []
    def grow(p, d, length, rad, lvl):
        n = 26 if lvl == 0 else 8; pts = [p]; rads = [rad * (1.9 if lvl == 0 and roots else 1)]; dd = d.copy()
        for k in range(1, n):
            dd = dd + rs.normal(0, bend * (1 if lvl == 0 else 3), 3); dd[2] += 0.03 * lvl; dd /= np.linalg.norm(dd)
            pts.append(pts[-1] + dd * length / n); t = k / (n - 1)
            flare = 1 + 0.9 * math.exp(-t * 22) if lvl == 0 and roots else 1
            rads.append(rad * (1 - 0.72 * t) * flare)
        parts.append(tube(pts, rads, 20 if lvl == 0 else 7, 0.10 if lvl == 0 else 0.04, seed + lvl))
        if lvl >= levels - 1: tips.extend(pts[3:])
        if lvl < levels:
            kids = [13, 6, 4][lvl] if lvl < 3 else 3
            for _ in range(kids):
                t = rs.uniform(first if lvl == 0 else 0.3, 0.98); q = pts[int(t * (n - 1))]
                an = rs.uniform(0, 2 * math.pi); out = np.array([math.cos(an), math.sin(an), upward + rs.uniform(-0.2, 0.3)])
                nd = 0.35 * dd + out; nd /= np.linalg.norm(nd)
                grow(q, nd, length * rs.uniform(0.32, 0.5) * (1.1 - 0.5 * t), rads[int(t * (n - 1))] * 0.5, lvl + 1)
    grow(np.zeros(3), np.array([rs.normal(0, 0.04), rs.normal(0, 0.04), 1.0]), h, r, 0)
    v, f = merge(parts); trunk = mesh('trunk', v, f, bark, link=False)
    lv, lf = leaves(np.array(tips), spread, leafn, leafsize, rs)
    return trunk, mesh('leaves', lv, lf, leaf, smooth=False, link=False)

def plant(t, loc, rot, s):
    for m in t: obj(m, loc, (0, 0, rot), s)

def blades(mat_, seed, n=90, h=0.35, w=0.008, spread=0.16, lean=0.5):
    rs = np.random.RandomState(seed); V, F = [], []
    for k in range(n):
        an = rs.uniform(0, 6.28); r = spread * math.sqrt(rs.uniform()); base = np.array([r * math.cos(an), r * math.sin(an), -0.03])
        d = rs.uniform(0, 6.28); side = np.array([-math.sin(d), math.cos(d), 0]); hh = h * rs.uniform(0.45, 1.15); l = lean * rs.uniform(0.2, 1) * hh
        o = len(V)
        for t, ww in ((0, 1), (0.4, 0.9), (0.75, 0.6), (1, 0.05)):
            c = base + np.array([math.cos(d) * l * t * t, math.sin(d) * l * t * t, hh * t * (1 - 0.15 * t)])
            V += [c - side * w * ww, c + side * w * ww]
        F += [[o, o + 1, o + 3, o + 2], [o + 2, o + 3, o + 5, o + 4], [o + 4, o + 5, o + 7, o + 6]]
    return mesh('blades', V, F, mat_, link=False)

def fern(mat_, seed, fronds=11, L=0.75):
    rs = np.random.RandomState(seed); V, F = [], []
    for k in range(fronds):
        an = k / fronds * 6.28 + rs.normal(0, 0.2); out = np.array([math.cos(an), math.sin(an), 0]); side = np.array([-out[1], out[0], 0]); ln = L * rs.uniform(0.7, 1.15)
        for i in range(2, 26):
            t = i / 26; c = out * ln * t + np.array([0, 0, ln * (0.95 * t - 1.05 * t * t) + 0.02]); wl = ln * 0.27 * math.sin(math.pi * min(1, t * 0.9 + 0.12))
            for sg in (-1, 1):
                o = len(V); tip = c + side * sg * wl + out * wl * 0.35 - np.array([0, 0, wl * 0.25])
                V += [c, c + (tip - c) * 0.45 + out * 0.016, tip, c + (tip - c) * 0.45 - out * 0.016]; F.append([o, o + 1, o + 2, o + 3])
    return mesh('fern', V, F, mat_, smooth=False, link=False)

def rock(mat_, seed, flat=0.7):
    bpy.ops.mesh.primitive_ico_sphere_add(subdivisions=5, radius=1); o = bpy.context.object; m = o.data
    v = np.zeros(len(m.vertices) * 3, np.float32); m.vertices.foreach_get('co', v); v = v.reshape(-1, 3)
    d = 1 + 0.16 * fbm(v[:, 0] + v[:, 2] * 0.7, v[:, 1] - v[:, 2] * 0.5, seed, 6, 1.6); v = v * d[:, None]; v[:, 2] *= flat
    m.vertices.foreach_set('co', v.ravel().astype(np.float32)); m.update(); m.materials.append(mat_)
    m.polygons.foreach_set('use_smooth', np.full(len(m.polygons), True)); bpy.data.objects.remove(o); return m

def scatter(meshes, n, zf, x=(-20, 20), y=(1.5, 35), s=(0.7, 1.3), keep=None, seed=3, tilt=0.1, near=1.6):
    """Rải dày ở gần, thưa dần ở xa."""
    rs = np.random.RandomState(seed); k = 0
    while k < n:
        yy = y[0] + (y[1] - y[0]) * rs.uniform() ** near; half = min(x[1], 1.2 + yy * 0.62); xx = rs.uniform(-half, half)
        k += 1
        if keep and not keep(xx, yy, rs): continue
        obj(meshes[rs.randint(len(meshes))], (xx, yy, float(zf(xx, yy))), (rs.normal(0, tilt), rs.normal(0, tilt), rs.uniform(0, 6.28)), rs.uniform(*s))

def mushroom(cap, stem, seed):
    rs = np.random.RandomState(seed); h = rs.uniform(0.7, 1.0); r = rs.uniform(0.35, 0.55); b = rs.normal(0, 0.1)
    s = tube([(b * t * t, 0, h * t) for t in np.linspace(0, 1, 8)], [0.07 - 0.03 * t for t in np.linspace(0, 1, 8)], 12)
    prof = [(0.05, -0.02), (0.75, -0.04), (1.0, -0.10), (0.98, 0.0), (0.82, 0.22), (0.5, 0.40), (0.2, 0.47), (0.01, 0.48)]
    k = 28; th = np.linspace(0, 6.283, k, endpoint=False)
    v = np.array([[b + r * p * math.cos(t), r * p * math.sin(t), h + r * z] for p, z in prof for t in th]); i = np.arange(len(v)).reshape(len(prof), k); j = np.roll(i, -1, 1)
    return mesh('stem', *s, stem, link=False), mesh('cap', v, np.stack([i[:-1], j[:-1], j[1:], i[1:]], -1).reshape(-1, 4), cap, link=False)

# ---------- render và hậu kỳ ----------
def render(tag):
    """Trả về ảnh tuyến tính RGB, độ phủ và độ sâu (mét)."""
    s = bpy.context.scene; vl = s.view_layers[0]; vl.use_pass_z = True
    path = os.path.join(OUT, '_' + tag)
    s.render.image_settings.file_format = 'OPEN_EXR'
    s.render.filepath = path + '.exr'; s.render.image_settings.color_mode = 'RGBA'
    # Độ sâu: lượt render thứ hai rất rẻ, mọi vật phát đúng khoảng cách tới máy ảnh.
    bpy.ops.render.render(write_still=True)
    rgba = load(path + '.exr')
    dm = mat('depth', lambda nt: N(nt, 'Emission', Strength=nt.nodes.new('ShaderNodeCameraData').outputs['View Distance']).outputs[0])
    vl.material_override = dm; s.cycles.samples = 4; s.cycles.use_denoising = False
    s.render.filepath = path + 'z.exr'; bpy.ops.render.render(write_still=True); z = load(path + 'z.exr')
    a = z[..., 3]; depth = np.where(a > 0.02, z[..., 0] / np.maximum(a, 0.02), 1e4)
    for e in ('.exr', 'z.exr'): os.remove(path + e)
    return rgba[..., :3], rgba[..., 3], depth

def load(p):
    im = bpy.data.images.load(p); im.colorspace_settings.name = 'Non-Color'; a = np.zeros(W * H * 4, np.float32); im.pixels.foreach_get(a)
    return a.reshape(H, W, 4)[::-1].copy()

def blur(a, px):
    """Nhòe mượt ảnh số thực ở khổ nhỏ rồi phóng lại."""
    k = max(1, int(px / 4)); h, w = a.shape[:2]; sm = a[:h // k * k, :w // k * k].reshape(h // k, k, w // k, k, -1).mean((1, 3)); r = max(1, int(px / k))
    ker = np.exp(-0.5 * (np.arange(-3 * r, 3 * r + 1) / r) ** 2); ker /= ker.sum()
    for ax in (0, 1):
        p = [(0, 0)] * 3; p[ax] = (3 * r, 3 * r); q = np.pad(sm, p, mode='edge'); sm = np.apply_along_axis(lambda v: np.convolve(v, ker, 'valid'), ax, q)
    ims = [np.asarray(Image.fromarray(sm[..., c].astype(np.float32)).resize((w, h), Image.BICUBIC)) for c in range(sm.shape[2])]
    return np.stack(ims, -1)

def uv():  # x sang phải, y xuống dưới, 0..1
    return np.meshgrid((np.arange(W) + 0.5) / W, (np.arange(H) + 0.5) / H)

def rays(src, center, strength, steps=60, length=0.75):
    """Tia sáng xuyên tán: kéo nhòe vùng sáng ra xa nguồn."""
    k = 4; s = src[::k, ::k].copy(); h, w = s.shape[:2]; yy, xx = np.mgrid[0:h, 0:w]; acc = np.zeros_like(s); cx, cy = center[0] * w, center[1] * h; tw = 0
    for i in range(steps):
        t = 1 - length * i / steps; g = 0.965 ** i; tw += g
        acc += g * s[np.clip(cy + (yy - cy) * t, 0, h - 1).astype(int), np.clip(cx + (xx - cx) * t, 0, w - 1).astype(int)]
    return blur(np.stack([np.asarray(Image.fromarray((acc[..., c] / tw).astype(np.float32)).resize((W, H), Image.BICUBIC)) for c in range(3)], -1), 6) * strength

def sky_gradient(stops):
    _, y = uv(); p = [s[0] for s in stops]
    return np.stack([np.interp(y, p, [s[1][c] for s in stops]) for c in range(3)], -1)

def stars(n, seed=5, milky=None):
    rs = np.random.RandomState(seed); im = np.zeros((H, W, 3)); k = H / 2048
    for _ in range(n):
        x, y = rs.uniform(0, W), rs.uniform(0, H)
        if milky:
            t = rs.uniform(-0.2, 1.2)
            if rs.uniform() < 0.72: x = (milky[0] + (milky[2] - milky[0]) * t + rs.normal(0, 0.085)) * W; y = (milky[1] + (milky[3] - milky[1]) * t + rs.normal(0, 0.05)) * H
        m = rs.pareto(1.6) * 0.16 + 0.05; r = (0.55 + min(m, 4) * 0.35) * k + 0.25; c = np.array([1, rs.uniform(0.85, 1), rs.uniform(0.75, 1.25)]) * min(m, 5); q = int(r * 3 + 2)
        x0, y0 = int(x), int(y)
        if not (q < x0 < W - q and q < y0 < H - q): continue
        g = np.mgrid[-q:q + 1, -q:q + 1]; im[y0 - q:y0 + q + 1, x0 - q:x0 + q + 1] += np.exp(-((g[0] - y + y0) ** 2 + (g[1] - x + x0) ** 2) / (2 * r * r))[..., None] * c
    return im

def noise2(seed, f, octaves=6):
    x, y = uv(); return fbm(x * 0.75, y, seed, octaves, f)

def moon(im, cx, cy, r, color, power):
    x, y = uv(); dx, dy = (x - cx) * W / H, y - cy; d = np.hypot(dx, dy) / r
    face = np.clip((1 - d) / 0.03, 0, 1) * (0.82 + 0.14 * fbm(dx / r, dy / r, 11, 5, 2.2)) * np.clip(1.05 - 0.25 * d * d, 0, 1)
    halo = 0.20 * np.exp(-np.maximum(d - 1, 0) * 0.9) + 0.06 * np.exp(-np.maximum(d - 1, 0) * 0.22)
    return im * (1 - np.clip((1 - d) / 0.03, 0, 1))[..., None] + (face + halo)[..., None] * np.array(color) * power

def finish(name, im, exposure=1.0, bloom=0.10, vignette=0.25, contrast=1.0):
    im = np.maximum(im * exposure, 0)
    im = im + bloom * (blur(np.minimum(np.maximum(im - 0.7, 0), 6), H / 90) + 0.7 * blur(np.minimum(np.maximum(im - 0.7, 0), 6), H / 25))
    x, y = uv(); im *= (1 - vignette * np.clip(((x - 0.5) ** 2 * 1.6 + (y - 0.5) ** 2 * 1.6), 0, 1))[..., None]
    a = 2.51 * im * im * 0.36 + 0.03 * im * 0.6; im = np.clip(a / (2.43 * im * im * 0.36 + 0.59 * im * 0.6 + 0.14), 0, 1)
    im = np.where(im < 0.0031308, im * 12.92, 1.055 * np.maximum(im, 1e-6) ** (1 / 2.4) - 0.055)
    if contrast != 1: im = np.clip(0.5 + (im - 0.5) * contrast, 0, 1)
    im = np.clip(im + np.random.RandomState(1).normal(0, 0.003, im.shape), 0, 1)
    Image.fromarray((im * 255 + 0.5).astype(np.uint8)).save(os.path.join(OUT, name + '.webp'), quality=90, method=6)

def fog(im, a, z, sky, color, density, floor=None):
    """Sương theo độ sâu; floor=(độ cao, dày) thêm lớp sương là là mặt đất."""
    f = 1 - np.exp(-np.minimum(z, 400) * density)
    if floor is not None: f = 1 - (1 - f) * (1 - floor)
    f = f[..., None]; col = np.asarray(color); geo = im / np.maximum(a, 1e-3)[..., None]
    return (geo * (1 - f) + col * f) * a[..., None] + sky * (1 - a[..., None])

def over(im, a, sky): return im + sky * (1 - a[..., None])

exec(open(os.path.join(os.path.dirname(os.path.abspath(__file__)), 'scenes.py'), encoding='utf-8').read())
os.makedirs(OUT, exist_ok=True)
SCENES[NAME](NAME)
