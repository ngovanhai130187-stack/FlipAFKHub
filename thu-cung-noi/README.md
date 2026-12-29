# Thú Cưng Nổi

Ứng dụng Android nhỏ cho một con vật sống trên màn hình điện thoại, đi lại phía trên mọi ứng dụng khác. Có mèo, chó, capybara, lợn, cánh cụt và gấu mèo.

Đây là dự án Gradle riêng, không dùng chung mã với Pixdesk và không ảnh hưởng tới bản build của Pixdesk.

- Mã gói: `vn.thucungnoi.app`, phiên bản 1.0.0
- Chạy từ Android 12 (API 31), nhắm tới Android 17 (API 37)

## Nguồn gốc

Ý tưởng "con vật trên màn hình" lấy cảm hứng từ phần giới thiệu công khai của [Pet Cursor](https://github.com/vinhhd227/pet-cursor-issues) (@vinhhd227), một ứng dụng máy tính mã nguồn đóng. Điều khoản của Pet Cursor cấm dịch ngược, làm bản phái sinh và lấy hình, chuyển động, âm thanh ra dùng, nên dự án này không chứa phần nào của ứng dụng đó: mã, hình vẽ và tiếng kêu đều viết mới. Hai ứng dụng không liên quan tới nhau.

## Build

```sh
export ANDROID_HOME=/đường/dẫn/tới/sdk   # cần platforms;android-37.2 và build-tools
./gradlew testDebugUnitTest assembleRelease
```

APK nằm ở `app/build/outputs/apk/release/app-release.apk`, ký bằng khóa cố định có sẵn trong repo (`../app/pixdesk-signing.p12`).

## Mã nguồn

| Tệp | Việc |
|---|---|
| `PetSim.kt` | Hành vi con vật và đồ chơi, thuần Kotlin |
| `PetTouch.kt` | Phân biệt chạm, vuốt ve, nhấc và lắc |
| `Species.kt` | Các loài, bộ lông, tốc độ |
| `PetArt.kt` | Vẽ bằng nét vector |
| `PetSounds.kt` | Tổng hợp tiếng kêu |
| `PetOverlay.kt` | Hai cửa sổ nổi: con vật và đồ chơi |
| `PetService.kt` | Dịch vụ nền và thông báo |
| `MainActivity.kt` | Màn cài đặt và khung chơi thử |

## Giới hạn

- Android không cho ứng dụng biết ngón tay chạm ở đâu trong ứng dụng khác, chỉ biết lúc nào có chạm. Vì vậy con vật không tự đuổi theo ngón tay; muốn dẫn nó đi thì kéo chấm laser hoặc ném đồ chơi.
- Chỗ con vật đang đứng nhận chạm thay cho ứng dụng bên dưới. Kéo nó sang chỗ khác khi cần bấm vào đó.
- Vài ứng dụng ngân hàng và màn hình bảo mật của hệ thống tự ẩn mọi cửa sổ nổi.
