# Nhân vật Lily 3D

Lily là người lớn hư cấu, không dựa trên người thật nào.

## Cách hiển thị

Mô hình 3D được kết xuất sẵn bằng Blender Cycles thành khung hình WebP nền trong suốt (560 × 1400, 15 hình/giây)
trong `app/src/main/assets/lily`. Điện thoại chỉ giải nén và vẽ từng tấm, không tính 3D, nên ánh sáng, tóc và lụa
đẹp hơn mà vẫn nhẹ máy.

| Thư mục | Nội dung |
| --- | --- |
| `idle`, `listen`, `think`, `talk` | Vòng lặp chờ, nghe, nghĩ, nói |
| `toListen`, `toThink`, `toTalk` | Chuyển từ dáng chờ sang dáng tương ứng, chạy ngược khi quay về |
| `*m.webp` | Bốn khẩu hình (hé, há, bẹt, tròn) cho khung hình cùng số |
| `mouth.txt` | Chỗ đặt khẩu hình trong khung hình |

- `LilyTimeline` chọn khung hình, `LilyFrameStore` giải nén vào bộ nhớ dùng lại, `LilyLipSync` chọn khẩu hình theo chữ đang đọc.
- Tiết kiệm pin hoặc máy ấm (`THERMAL_STATUS_MODERATE`): còn 7,5 hình/giây.
- Máy nóng (`THERMAL_STATUS_SEVERE`) hoặc tắt hiệu ứng chuyển động: hình tĩnh.
- Chờ khoảng 48 giây không ai hỏi: đứng yên cho tới lần hỏi kế tiếp.

## Nguồn và giấy phép

Lưới cơ thể gốc, các biến dạng hình thể và trọng số xương lấy từ [MakeHuman / MPFB](https://github.com/makehumancommunity/mpfb2),
phần tài nguyên phát hành theo CC0 1.0 (dùng tự do, không cần ghi công). Khuôn mặt, tóc, áo dài, hoa sen thêu,
ánh sáng và cử động do dự án này tự dựng.
