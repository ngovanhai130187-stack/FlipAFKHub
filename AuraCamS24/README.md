# AuraCam S24

Ứng dụng chụp chân dung nghệ thuật cho Samsung Galaxy S24 Ultra. Nó tìm người trong khung hình, tách tới từng sợi tóc, làm đẹp nhẹ, rồi đặt người vào rừng cổ tích, hồ trăng, rừng phát sáng... và chiếu sáng lại người theo đúng nguồn sáng của cảnh. Mọi xử lý chạy trên máy.

### [⬇ Tải bản mới nhất (APK)](../../releases/latest/download/AuraCamS24.apk)

Cần Android 12 trở lên, chip arm64. Máy Samsung có thể phải tắt **Auto Blocker** trước khi cài.

## Dùng thế nào

- **Cảnh:** 6 cảnh có sẵn, hoặc thêm ảnh, video, gói `.zip` của bạn. Ứng dụng tự đo hướng sáng, nhiệt độ màu và độ sáng của ảnh nền.
- **Hiệu ứng, Màu:** xếp chồng bụi sáng, bokeh, vệt sáng, sương, cánh hoa, rồi phủ bảng màu (LUT).
- **Chỉnh:** Hòa trộn, Viền sáng, Làm đẹp, Mịn da, Sáng mắt, Đều màu da, Thon hàm, Khối mặt, Xóa phông, Hạt phim.
- **Trước/Sau:** nút ở góc phải dưới khung ngắm, kéo vạch để so sánh.
- **Lấy nét:** chạm để lấy nét và đo sáng, giữ để khóa nét, phơi sáng và cân bằng trắng. Phím âm lượng là nút chụp.
- **Lưu:** `DCIM/AuraCam` có ảnh đã ghép, ảnh gốc (tắt được) và tệp DNG nếu chọn kiểu RAW.

## Cập nhật

Ứng dụng tự xem có bản mới không mỗi khi mở. Có thì nút Cài đặt hiện chấm vàng; bấm **Cập nhật ngay** là tải và cài ngay trong ứng dụng. Nguồn tải là trang Releases của repo này nên **repo phải để công khai**.

Phát hành bản mới: tăng `appVersion` trong `app/build.gradle.kts` rồi đẩy lên `main`. GitHub Actions tự kiểm thử, build, ký và đăng APK. Không tăng số thì chỉ kiểm thử và build.

Khóa ký `app/signing.p12` nằm công khai trong repo để máy nào build cũng cài đè được. Ai có khóa này cũng ký được một APK giả cùng tên, nên chỉ tải APK từ trang Releases ở đây.

## Cấu trúc

| Thư mục | Nội dung |
|---|---|
| `app/.../camera/CameraEngine.kt` | CameraX: ống kính, zoom, khóa AE/AF/AWB, HDR, chụp đêm, RAW |
| `app/.../ml/SegmentationProcessor.kt` | MediaPipe Selfie Multiclass (GPU) và Face Landmarker |
| `app/.../vision/` | Mặt nạ, soi riêng vùng đầu, pháp tuyến khuôn mặt từ lưới 3D |
| `app/.../scene/` | Gói cảnh, đo sáng ảnh nền, bảng màu |
| `app/.../pipeline/CompositePipeline.kt` | Chuỗi shader dùng chung cho xem trước và ảnh chụp |
| `app/.../pipeline/Harmonizer.kt` | Khớp phơi sáng, nhiệt độ màu, tương phản |
| `app/src/main/assets/shaders/beauty_and_relight.frag` | Shader chính: làm đẹp, chiếu sáng lại, viền sáng, ghép |
| `app/.../render/` | Luồng xem trước và luồng xử lý ảnh độ phân giải cao, mỗi luồng một EGL context |
| `app/.../ui/` | Giao diện Compose |
| `host/` | Chạy đúng phần lõi trên máy tính Linux bằng Mesa để xem ảnh ghép không cần điện thoại |
| `tools/` | Mã Blender dựng 6 phông nền; chạy mô hình cho `host` |

## Cách ghép

1. **Tách người.** Mô hình cho xác suất tóc, da, mặt, áo ở khổ 256×256. Ảnh chụp được soi thêm lần nữa riêng vùng người và vùng đầu. Bộ lọc dẫn hướng (guided filter) kéo mép mặt nạ bám theo ảnh gốc ở độ phân giải đầy đủ.
2. **Lấy lại màu viền.** Tính màu người và màu nền cũ quanh mép rồi trừ phần nền cũ ra khỏi điểm ảnh bán trong suốt, nên tóc không bị viền trắng.
3. **Làm đẹp.** Tách tần số: chỉ bớt dải giữa (đốm, quầng), giữ dải mịn là lỗ chân lông.
4. **Khớp ánh sáng.** Phơi sáng, nhiệt độ màu, tương phản và độ bão hòa của người đi theo số đo của cảnh.
5. **Chiếu sáng lại.** Khuôn mặt dùng pháp tuyến từ lưới 478 điểm, thân người dùng pháp tuyến phồng lên từ hình bóng. Viền sáng chỉ xuất hiện ở mép quay về nguồn sáng, và ánh nền quấn nhẹ quanh mép.
6. **Đồng nhất.** Nền được thêm nhiễu theo ISO của tấm ảnh, rồi cả khung chung một lớp hạt, LUT và sương.

## Gói cảnh

Tệp `.zip` có `pack.json`, ảnh hoặc video nền, và LUT `.cube` nếu muốn, tất cả nằm ngay ở gốc. Cách dễ nhất là xuất một cảnh trong Cài đặt rồi sửa.

```json
{
  "format": 1, "id": "ho_trang", "name": "Hồ trăng",
  "background": "bg.jpg", "video": false,
  "lut": "moon_silver", "lutAmount": 0.55, "blur": 0.22,
  "fx": { "dust": 0.2, "bokeh": 0, "beam": 0, "mist": 0.35, "petal": 0 },
  "light": {
    "x": -0.5, "y": 0.66, "z": -0.3, "u": 0.27, "v": 0.17,
    "color": [0.78, 1.0, 1.42], "ambient": [0.34, 0.5, 0.86], "shadow": [0.001, 0.004, 0.014],
    "key": 0.035, "contrast": 1.05, "haze": 0.03, "kelvin": 9500
  }
}
```

`x` sang phải, `y` lên trên, `z` về phía máy ảnh (âm là sáng từ sau lưng người). `u`, `v` là vị trí nguồn sáng trên ảnh. Màu ở không gian tuyến tính. Bỏ cả mục `light` thì ứng dụng tự đo.

## Cần thử trên S24 Ultra thật

| Việc | Cách thử | Đạt khi |
|---|---|---|
| Nhiệt | Mở khung xem trước 10 phút ở 25°C, rồi chụp liền 20 tấm | Vẫn 24 hình/giây trở lên. Máy nóng thì app tự giảm nhịp nhận diện; rất nóng thì hạ độ phân giải và tắt hiệu ứng |
| Bộ nhớ | Chụp liền 20 tấm, xem `adb shell dumpsys meminfo vn.auracam.s24` | Trở về gần mức ban đầu sau khi ghép xong. Thiếu bộ nhớ thì app tự ghép lại ở cạnh 3072 rồi 2048 |
| Thời gian ghép | `adb logcat -s CameraViewModel` | Dưới 3 giây cho ảnh 12 MP |
| Tóc ngược sáng | Đứng trước cửa sổ, tóc xõa, tóc uốn, tóc bạc | Không viền trắng, không mất mảng tóc lớn |
| Viền khó | Kính gọng mảnh, áo trùng màu nền, tay xòe, khăn voan | Ghi lại lỗi: gọng kính mảnh dễ bị mất vì mô hình không nhận |
| Độ trễ mặt nạ | Lắc đầu, vẫy tay trước máy | Mép không trễ thấy rõ |
| Ống kính | Bấm 0,6× 1× 3× 5×, cả ở HDR và Đêm | Đổi đúng ống kính, khung không méo, không xoay sai |
| Camera trước | Tự chụp, so ảnh lưu với khung ngắm | Cùng chiều, không lật ngược |
| HDR, Đêm, RAW | Xem nút nào hiện, chụp từng kiểu | Nút chỉ hiện khi máy hỗ trợ; DNG mở được trong Lightroom |
| Màu da | Người da sáng, da ngăm, trong cảnh xanh lam ngọc | Da không xám; nếu xám thì giảm Hòa trộn |
| Cập nhật | Cài bản cũ rồi phát hành bản mới | Hiện chấm vàng, cài đè, giữ thiết lập |

## Giới hạn hiện tại

- Samsung đã ngừng Camera SDK riêng. HDR và chụp đêm của hãng đi qua CameraX Extensions; máy không mở thì dùng Ultra HDR hoặc đường chụp chuẩn.
- Ảnh ghép tối đa 4080 điểm cạnh dài (12 MP) và là JPEG thường; ảnh gốc giữ nguyên lớp HDR.
- Ảnh luôn theo chiều dọc, đúng như khung ngắm.

## Thử trên máy tính

```bash
python tools/segment.py anh.jpg /tmp/nguoi
./gradlew :host:render -Pa="/tmp/nguoi /tmp/ra_%.png moonlit_lake,fairy_glade"
```

## Nguồn gốc

Mô hình Selfie Multiclass và Face Landmarker của [MediaPipe](https://ai.google.dev/edge/mediapipe) (Apache 2.0). Sáu phông nền do `tools/render_scenes.py` dựng, không dùng ảnh của người khác.
