# FlipAFK Hub (One UI 9 Edition)

Ứng dụng hỗ trợ treo máy AFK, bảng tác vụ nhanh One UI 9 và chế độ DeX Mini cho Samsung Galaxy Z Flip 5 (Flex Window 720×748) & màn hình rời / TV.

## Cách lấy file `.apk` để cài test trên máy

### Cách 1: Build trực tiếp bằng Android Studio (Offline)
1. Mở **Android Studio** → chọn **Open** → trỏ tới thư mục `FlipAFKHub`.
2. Đợi Gradle đồng bộ xong.
3. Trên thanh menu chọn **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
4. File APK xuất ra nằm tại:
   `app/build/outputs/apk/debug/app-debug.apk`
5. Chép file `.apk` vào Z Flip 5 và cài đặt.

### Cách 2: Lấy file `.apk` tự động qua GitHub Actions (Không cần cài Android Studio)
1. Đẩy thư mục `FlipAFKHub` lên một repository GitHub bất kỳ.
2. Vào tab **Actions** trên GitHub → chọn workflow **Build FlipAFK Hub APK** → bấm **Run workflow**.
3. Sau ~2 phút, tải file nén `FlipAFKHub-OneUI9-debug-apk` chứa `app-debug.apk` về cài thẳng lên Z Flip 5.
