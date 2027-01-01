"""Chạy mô hình của app trên một ảnh rồi ghi kết quả cho module host.
   python segment.py <ảnh> <thư mục ra>   (cần pip install mediapipe pillow numpy)"""
import sys, os, numpy as np, mediapipe as mp
from PIL import Image
from mediapipe.tasks import python as T
from mediapipe.tasks.python import vision as V
M = os.path.join(os.path.dirname(os.path.abspath(__file__)), '../app/src/main/assets/models/')
im = Image.open(sys.argv[1]).convert('RGB'); out = sys.argv[2]; os.makedirs(out, exist_ok=True)
w, h = im.size  # cắt về 3:4 như máy ảnh
if w * 4 > h * 3: nw = h * 3 // 4; im = im.crop(((w - nw) // 2, 0, (w + nw) // 2, h))
else: im = im.crop((0, 0, w, w * 4 // 3))
im.save(out + '/photo.png'); w, h = im.size
seg = V.ImageSegmenter.create_from_options(V.ImageSegmenterOptions(base_options=T.BaseOptions(model_asset_path=M + 'selfie_multiclass.tflite'), output_confidence_masks=True, output_category_mask=False))
def parts(i, f):
    r = seg.segment(mp.Image(image_format=mp.ImageFormat.SRGB, data=np.array(i.resize((256, 256), Image.BOX)))).confidence_masks
    m = [x.numpy_view().squeeze().astype('<f4') for x in r]; open(f, 'wb').write(np.array([256, 256], '<i4').tobytes() + b''.join(x.tobytes() for x in m[1:])); return m
parts(im, out + '/parts.bin')
fl = V.FaceLandmarker.create_from_options(V.FaceLandmarkerOptions(base_options=T.BaseOptions(model_asset_path=M + 'face_landmarker.task'), num_faces=3))
r = fl.detect(mp.Image(image_format=mp.ImageFormat.SRGB, data=np.array(im)))
open(out + '/face.txt', 'w').write('\n'.join(' '.join(f'{v:.6f}' for p in f for v in (p.x, p.y, p.z)) for f in r.face_landmarks))
if r.face_landmarks:  # vùng đầu, cùng công thức với HeadCrop trong app
    f = r.face_landmarks[0]; x0, x1 = min(p.x for p in f), max(p.x for p in f); y0, y1 = min(p.y for p in f), max(p.y for p in f); cx, cy = (x0 + x1) / 2, (y0 + y1) / 2
    s = max((x1 - x0) * w, (y1 - y0) * h) * 1.35; b = [max(0, cx - s / w), max(0, cy - s / h), min(1, cx + s / w), min(1, cy + s / h)]
    parts(im.crop((int(b[0] * w), int(b[1] * h), int(b[2] * w), int(b[3] * h))), out + '/crop.bin'); open(out + '/crop.txt', 'w').write(' '.join(f'{v:.6f}' for v in b))
print(w, h, len(r.face_landmarks), 'khuôn mặt')
