# Pixdesk: không gian làm việc cho Samsung Galaxy Z Flip 5

Pixdesk là ứng dụng Android (Kotlin, Jetpack Compose, Material 3) với giao diện tiếng Việt. Ứng dụng làm ba việc chính:

- thay màn chủ trên màn hình ngoài Flex Window (720×748) khi gập máy;
- mở Samsung One UI Desktop (DeX) trên màn hình rời hoặc TV, không cần root;
- gom cài đặt nhanh, thông báo, bàn phím, hỗ trợ lái xe và trợ lý AI vào một chỗ.

Tên ứng dụng là `Pixdesk`, mã gói là `com.flipafk.hub`, tên dự án Gradle là `FlipAFKHub`. README này viết cho phiên bản **V3.1.0**.

## Tính năng

### Màn hình ngoài

- Ba trang: Ứng dụng, Đa nhiệm và Trạng thái. Lưới ứng dụng có 3, 4 hoặc 5 cột.
- Tự mở Pixdesk khi gập máy, tự xoay 4 chiều, chạm đúp để tắt màn hình. Ứng dụng mở trên màn ngoài cũng xoay theo cách cầm máy khi đã kết nối Gỡ lỗi không dây.
- Tắt màn lúc đang dùng ứng dụng nào thì bật lại vẫn ở ứng dụng đó.
- Kéo từ cạnh trên xuống để mở bảng điều khiển nhanh, kể cả khi đang ở ứng dụng khác.
- Chế độ an toàn cho ứng dụng ngân hàng: tự ẩn các lớp phủ của Pixdesk khi mở ứng dụng ngân hàng.
- Widget màn hình ngoài, widget lối tắt và widget bật tắt DeX.
- Theme chọn được, mặc định là Ban ngày.

### Desktop trên màn hình rời (DexB Personal 2.0)

- Mở Samsung One UI Desktop qua cáp USB-C/HDMI hoặc TV Smart View/Miracast.
- Lần lượt thử chạy thẳng trên màn rời, qua màn ảo do bộ điều khiển vẽ, rồi qua cửa sổ của Pixdesk; cách nào hỏng thì tự chuyển sang cách kế tiếp. One UI không mở được DeX thì dùng desktop của Pixdesk.
- Samsung không hỗ trợ chính thức DeX trên Z Flip 5, nên phải kết nối Gỡ lỗi không dây (hoặc Shizuku) trước.
- Có thể tự mở DeX khi cắm màn rời. Màn điện thoại có thể tự tắt sau 8 giây không chạm; chạm, gập máy hoặc bấm nút nguồn thì sáng lại.
- Toàn bộ cài đặt DeX mở được cả trên điện thoại lẫn ngay trên desktop (nút Cài đặt ở góc phải trên). Mục nào đổi được ngay thì áp dụng ngay, mục cần mở lại DeX thì có nút Mở lại DeX.
- Cài đặt riêng cho DeX: cửa sổ nổi, tự ẩn thanh tác vụ, độ phân giải, tỷ lệ khung hình, cỡ hiển thị, tần số quét tới 165 Hz, kiểu và cỡ con trỏ.
- Khổ ứng dụng trên DeX: YouTube, Facebook, TikTok… mở thành cửa sổ dọc như điện thoại, phóng to thì chữ và nút lớn như trên TV. Ứng dụng xem tin, xem phim đang chạy sẵn trên điện thoại được đóng rồi mở lại khi mang sang DeX. Đổi ở mục Khổ ứng dụng trên DeX.
- Đưa chuột sát mép trên cửa sổ để hiện thanh kéo: giữ và kéo để dời, bấm đúp để phóng to, ba nút xanh, vàng, đỏ ở đầu phải. Các nút của Pixdesk cần bật Trợ năng để vẫn hiện khi ứng dụng Cài đặt đang mở.
- Sạc trực tiếp bỏ qua pin (thử nghiệm, tắt sẵn): cần bộ sạc PD từ 25 W; Pixdesk trả cài đặt sạc về như cũ khi tắt DeX.
- Dùng điện thoại làm bàn di chuột và bàn phím cho desktop, xoay riêng màn rời, xếp 2, 3, 4 hoặc 6 cửa sổ.
- Đưa chuột tới góc phải trên của cửa sổ thì hiện ba nút: xanh phóng to hoặc thu nhỏ, vàng hạ xuống, đỏ đóng; giữ và kéo cụm nút để dời cửa sổ. Nút Cài đặt và Lái xe nằm ở góc phải trên của desktop, tự thu nhỏ khi có cửa sổ nằm tới đó; nút ba chấm mở điều khiển TV, đổi hình nền và chia màn hình. Quay lại, Home, đa nhiệm dùng đúng ba nút có sẵn của One UI (cần bật Trợ năng Pixdesk để chúng điều khiển desktop).
- Màn hình tắt theo đúng thời gian sáng màn hình của điện thoại, kể cả khi dùng DeX (đổi được ở mục Cho máy nghỉ khi bỏ quên DeX). Đang xem phim hoặc xe đang chạy thì không tắt. Mục Thời gian sáng màn hình cho biết ứng dụng nào đang giữ màn sáng và đổi được thời gian ngay tại chỗ, kể cả khi trang của Samsung bị khóa.
- Khi DeX chạy, ứng dụng và Lái xe chỉ mở trên màn rời, điện thoại thành bàn điều khiển (tắt được ở mục Chỉ chạy trên DeX). Ứng dụng ngân hàng vẫn mở trên điện thoại.
- Màn lái xe riêng cho màn rời: bản đồ, tốc độ, nhạc, cuộc gọi, lệnh nói, tin giao thông, thời tiết, giá xăng và đồng hồ xe qua bộ OBD-II ELM327 Bluetooth (chỉ đọc).
- Giá xăng và tin mới được tải lại vài giờ một lần khi có mạng, và thường xuyên hơn khi đang mở màn lái xe. Thời tiết lấy từ Open-Meteo theo vị trí đã làm tròn khoảng 1 km.
- Pixdesk chỉ có một biểu tượng: nhấn giữ biểu tượng để mở thẳng Lái xe, Cài đặt DeX, Điều khiển TV hoặc Nhật ký.
- **Nhật ký Pixdesk** ghi các lần mở màn, kết nối, mở DeX, lỗi và lần ứng dụng bị văng; chép, chia sẻ hoặc lưu thành tệp trong thư mục Tải xuống. Nhật ký chỉ nằm trong máy cho tới khi bạn tự gửi đi.
- Ba thẻ chính: DeX, Kết nối và Cài đặt. Các trang phụ gồm Shizuku, Màn hình ngoài, Tự động hóa và Giám sát hệ thống.
- Ô cài đặt nhanh `Desktop One UI` để bật/tắt DeX.

### Màn hình trong

- Bốn trang ở thanh dưới: Trang chủ, Ứng dụng, Nút nhanh và Cửa sổ; thông báo và cài đặt nằm ở góc trên.
- Trang chủ luôn nêu một việc cần làm: ghép đôi, nối lại, nối màn hình, mở hoặc điều khiển DeX.
- Trang **Kết nối**: trạng thái, các điều kiện cần có và cách ghép đôi. Trong lúc ghép đôi, Pixdesk đọc mã 6 số trong hộp mã của Cài đặt qua Trợ năng, hoặc cho bấm mã ngay trên một bảng nổi; việc đọc chỉ chạy sau khi bạn bấm Ghép đôi.
- Khi điện thoại quên Pixdesk, ứng dụng ngừng thử lại và hiện thông báo để ghép đôi lại.
- Bật/tắt nhanh Wi-Fi, Bluetooth, dữ liệu di động, điểm truy cập, đèn pin, không làm phiền, vị trí, máy bay, NFC, chế độ tối, tiết kiệm pin...
- Ẩn nhiều ứng dụng cùng lúc: tích chọn rồi lưu một lần. Chỉ ẩn trong Pixdesk, không ẩn trong ngăn ứng dụng của One UI.
- Thư mục ứng dụng, đổi hình nền và kiểu giao diện.
- Khoá cảm ứng màn trong, dành cho máy hỏng màn trong.

### Khác

- **Bàn phím Pixdesk**: bàn phím hệ thống, gõ tiếng Việt Telex và tiếng Anh.
- **Hỗ trợ lái xe**: tốc độ GPS, chỉ đường, biển báo và camera, có giọng đọc tiếng Việt. Dữ liệu lấy từ OpenStreetMap và các dịch vụ bản đồ công khai, nên có thể thiếu hoặc cũ.
- **Điều khiển TV, máy lạnh**: TV Samsung, LG và Android TV/Google TV qua Wi-Fi. Z Flip 5 không có cổng hồng ngoại, nên máy lạnh và TV đời cũ cần thêm bộ phát Broadlink RM; có sẵn mã Daikin, Gree, Midea, LG, hãng khác thì học từ điều khiển gốc.
- **Tắt hẳn Pixdesk**: dừng dịch vụ nền, gỡ lớp phủ và tắt Trợ năng của ứng dụng.

Chế độ treo máy AFK của các bản cũ không còn trong V3.1.0.

## Yêu cầu

- Android 9 (API 28) trở lên. Giao diện được thiết kế cho Galaxy Z Flip 5.
- Để dùng One UI Desktop và bật/tắt trực tiếp nhiều mục hệ thống: bật Gỡ lỗi không dây trong Tuỳ chọn nhà phát triển. Shizuku là lựa chọn thay thế cho phần Desktop.

## Cài đặt lần đầu

1. Tải tệp `Pixdesk-<phiên bản>-Build<số>-release.apk` ở trang [Releases](https://github.com/ngovanhai130187-stack/FlipAFKHub/releases/latest) và cài vào máy.
2. Mở Pixdesk và làm theo trang **Quyền của Pixdesk**:

| Bước | Quyền | Dùng để |
|---|---|---|
| Đầu tiên | Kết nối: ghép đôi bằng mã 6 số một lần | Bật/tắt trực tiếp mục hệ thống, mở Desktop |
| 1 | Cho phép cài đặt bị hạn chế | Cho phép bật Trợ năng với APK cài ngoài |
| 2 | Trợ năng `Pixdesk Quick Control` | Nút nhanh, thanh điều hướng, bàn phím nổi |
| 3 | Hiển thị trên ứng dụng khác | Giữ giao diện khi gập máy hoặc đổi ứng dụng |
| 4 | Sửa cài đặt hệ thống | Độ sáng, tự xoay |
| 5 | Đọc thông báo | Danh sách thông báo, điều khiển nhạc |
| 6 | Không làm phiền | Bật/tắt chế độ Không làm phiền |

Hỗ trợ lái xe cần thêm quyền vị trí. Ra lệnh bằng giọng nói khi lái xe cần quyền micro.

## Cập nhật

Pixdesk tự kiểm tra bản mới nhất trên GitHub Releases khi mở ứng dụng. Bấm **Cập nhật** để tải và cài đè, dữ liệu được giữ nguyên. Cũng có thể chọn một tệp APK đã tải sẵn trong phần cài đặt đầy đủ.

## Build

### Bằng GitHub Actions

Workflow `.github/workflows/build-apk.yml` chạy khi đẩy mã lên `main` hoặc `master`, khi có pull request, hoặc khi bấm chạy tay. Các bước:

1. Chạy unit test, build bản Release và Debug với JDK 17 và Gradle 8.9.
2. Tải hai APK lên mục Artifacts.
3. Nếu không phải pull request: đăng GitHub Release theo `versionName`, kèm `update-manifest.json`.

Khi `versionName` không đổi, lần chạy sau **xoá APK cũ và dời tag** của chính phiên bản đó. Mỗi lần đẩy lên `main` vì vậy đều phát hành bản cập nhật tới người dùng.

### Trên máy tính

Cần JDK 17, Android SDK 35 và Gradle 8.9. Kho mã không có Gradle wrapper, nên dùng lệnh `gradle` đã cài:

```bash
gradle testDebugUnitTest
KEY_ALIAS=1 gradle assembleDebug assembleRelease
```

`KEY_ALIAS=1` là cần thiết vì khoá trong `app/pixdesk-signing.p12` có tên `1`, còn `app/build.gradle.kts` mặc định tìm tên `pixdesk`. GitHub Actions không gặp chuyện này vì workflow tự đổi tên khoá sang `app/release.jks`.

APK nằm trong `app/build/outputs/apk/`. Bản build trên máy có `versionCode` là 11, thấp hơn bản phát hành, nên không cài đè lên bản đã tải từ Releases được. Đặt biến `GITHUB_RUN_NUMBER` lớn hơn số build hiện tại nếu cần cài đè.

### Đánh số phiên bản

- `versionName` đặt tay trong `app/build.gradle.kts`.
- `versionCode` = 10 + số lần chạy của GitHub Actions.

## Cấu trúc mã nguồn

Trong `app/src/main/java/`:

| Thư mục | Nội dung |
|---|---|
| `com/flipafk/hub/cover` | Màn hình ngoài |
| `com/flipafk/hub/dexb` | Cầu nối giữa Pixdesk và DexB Personal 2.0 |
| `com/flipafk/hub/dex` | Quản lý màn hình rời, cửa sổ và giao diện desktop đời trước |
| `com/flipafk/hub/service` | Dịch vụ nền, Trợ năng, đọc thông báo |
| `com/flipafk/hub/data` | Cài đặt, mở ứng dụng, ADB không dây, tự cập nhật |
| `com/flipafk/hub/quickpanel` | Bảng kéo từ cạnh trên |
| `com/flipafk/hub/keyboard` | Bàn phím Telex |
| `com/flipafk/hub/driving` | Chỉ đường, cảnh báo giao thông |
| `com/flipafk/hub/ui` | Các màn hình Compose |
| `vn/chrelay/dexbpersonal2` | DexB Personal 2.0: One UI Desktop, ghép đôi, tự động hóa |

Unit test nằm trong `app/src/test/java/`.
