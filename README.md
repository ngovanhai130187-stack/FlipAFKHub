# Pixdesk v5.0 — Desktop / DeX-like Workspace cho Samsung Galaxy Z Flip 5

Ứng dụng Android (Kotlin + Jetpack Compose + Material 3) mang phong cách **Pastel Glass tiếng Việt** tối ưu cho màn hình ngoài **Flex Window (720×748)** của Samsung Galaxy Z Flip 5, tích hợp đầy đủ:
- **Thanh Header 2 cụm viên thuốc nổi** (Giờ/Ngày tiếng Việt, trạng thái Wi-Fi/BT/Data/Âm thanh/Pin/Nhiệt độ + 5 nút chuyển tab & badge đỏ thông báo).
- **Trung tâm Thông báo thực (`PixdeskNotificationListenerService`)** + nút `Xoá tất cả` và `✕` từng thẻ.
- **Màn hình Cài đặt nhanh & Tuỳ chỉnh**:
  - Thẻ **Media / Audio** với thanh tiến trình gợn sóng, nguồn phát `Điện thoại` & điều khiển MediaSession.
  - Lưới **12 ô Quick Settings** bật/tắt trực tiếp (`Wi-Fi`, `Bluetooth`, `Dữ liệu`, `Điểm truy cập`, `Đèn pin` + 5 mức sáng, `Tự xoay`, `Không làm phiền`, `Vị trí`, `Máy bay`, `Khoá màn trong`, `Màn trong ảo`, `Thanh điều hướng`).
  - Khu vực **Tuỳ chỉnh** (`Cỡ giao diện` real-time scale, `Cỡ biểu tượng`, `Bàn phím cao`, `Chấm đếm thông báo`, `Hình nền`, `Ứng dụng đã ẩn`, `Ghim thanh Dock`, `Cài đặt Pixdesk đầy đủ`).
- **Màn hình Đa nhiệm / Cửa sổ đang mở** dạng thẻ ngang kèm nút `X` & `Đóng tất cả`.
- **Ngăn kéo ứng dụng** (`Tìm app`, gợi ý ngang, mục `Khác`, lưới icon, tạo `+ Thư mục`, ẩn app).
- **DeX-like Workspace + Chuột Bay (Air Mouse Gyro + Multi-Touch Trackpad) + Treo máy AFK**.

## Build APK tự động bằng GitHub Actions
Workflow `.github/workflows/build-apk.yml` tự động build cả **Release APK** và **Debug APK** mỗi khi push code lên nhánh `main` và tải lên mục **Artifacts**.
