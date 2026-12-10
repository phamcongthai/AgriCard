> ARCHIVED LOCAL/ORACLE FLOW: This document predates the NTAG215 cloud deployment. Follow README.md, Handofff.md and docs/CLOUD-DEPLOY.md for current security-branch steps.

# AgriCard Android — Kotlin native

Giao diện Android được viết bằng **Kotlin + native Android Views**, gọi REST bằng HttpURLConnection ở executor riêng. Không WebView, không load trang React. AGP 9.2.1 có [built-in Kotlin](https://developer.android.com/build/migrate-to-built-in-kotlin); không thêm kotlin-android plugin trùng lặp.

- MainActivity.kt: đăng nhập, trang chủ, khu vực được cấp, gửi hồ sơ/ảnh/PIN, trạng thái duyệt/bổ sung/từ chối, danh sách thẻ, đổi mật khẩu app và đăng xuất.
- ApiClient.kt: JSON API, header Bearer, timeout, lỗi HTTP; token chỉ trong RAM.
- Portrait.kt: document picker → decode có giới hạn → crop 160×200 → JPEG <=12.288 byte. Giữ Unicode ở DB, backend chuyển không dấu khi ghi thẻ.
- NativeUi.kt: native controls, màu xanh đồng nhất hệ thống, ScrollView và label accessibility.

## AgriCard Kiosk

Module `:kiosk` tạo APK riêng với mã gói `vn.agricard.kiosk`. App dùng Android Views và gọi các API `/public` và `/kiosk`. Màn hình công khai hiển thị cảm biến và lịch sử theo khu vực. Sau khi chọn thẻ ảo và xác thực PIN qua applet, nhân viên có thể xem nhật ký, bật/tắt thiết bị, hẹn giờ tưới, cấu hình tưới tự động theo bộ quyền và đổi PIN.

Trên màn hình **Khu vực được cấp**, chạm vào thẻ của khu vực muốn xem. Mở **Lịch sử thao tác** trong trang chi tiết để xem lệnh, thiết bị, người thao tác và kết quả của khu vực đó. Mở **Lịch sử cảm biến** để chọn chỉ số và xem các lần đo. Nút **Quay lại** hoặc thao tác Back của Android đưa bạn về khu vực đang xem.

Token phiên chỉ nằm trong RAM. Bấm **Hoàn tất** hoặc đưa app xuống nền để kết thúc phiên. Khi để app mở, kiosk cảnh báo sau 120 giây không tương tác và kết thúc phiên sau 15 giây nữa.

Kiosk tự kết nối khi mở. Bản mới cài trên giả lập mặc định dùng `http://10.0.2.2:8180`. Khi nâng cấp, kiosk tiếp tục dùng địa chỉ đã lưu. Để đặt địa chỉ LAN cho APK demo khi triển khai, chạy `.\scripts\Android.ps1 -Kiosk -Device <mã-thiết-bị> -KioskServerUrl http://192.168.1.20:8180` và thay IP bằng địa chỉ backend thực tế. Để dùng cổng chuyển tiếp qua USB, chạy với `-Port 8180` thay cho `-KioskServerUrl`.

Từ thư mục `android`, chạy `.\gradlew.bat :kiosk:assembleDebug`. APK nằm ở `kiosk/build/outputs/apk/debug/kiosk-debug.apk`. Từ thư mục gốc, chạy `.\Open-Android.cmd -Kiosk` để mở trên giả lập. Cho phép truy cập mạng nội bộ khi Android hỏi.

Để chạy kiểm thử tích hợp, build cả `:kiosk:assembleDebugAndroidTest`. Từ thư mục gốc chạy `python tests/android_kiosk.py --device emulator-5554 --backend-image agricard-backend` với đúng mã giả lập của bạn. Test tạo database và EEPROM tạm, cấp một thẻ riêng, thao tác trên giao diện Android và kiểm tra bơm tắt khi hết hạn. Cấu hình máy chủ ban đầu của app được khôi phục sau test.

## Build app nhân viên

Trong **Trang chủ → Khu vực được cấp**, chạm vào một khu vực để xem số đo cảm biến và thời điểm đo gần nhất. App cập nhật mỗi 15 giây khi đang xem, hoặc khi nhấn **Làm mới**. Các lệnh điều khiển thiết bị cần phiên kiosk đã xác thực thẻ và quyền thao tác tại khu vực đó.

Để theo dõi ngoài màn hình chính Android, mở một khu vực, chọn **Ghim widget lên màn hình chính** rồi xác nhận với Android. Bạn cũng có thể nhấn giữ khoảng trống trên màn hình chính, chọn **Tiện ích → Cảm biến AgriCard**, rồi chạm vào widget để chọn khu vực. Mỗi widget theo dõi một khu vực và hiển thị nhiệt độ, độ ẩm không khí, độ ẩm đất, ánh sáng cùng thời điểm của mẫu mới nhất.

Chạm vào tên khu vực để mở chi tiết, **Đổi khu vực** để chọn lại, hoặc **Làm mới** để lấy số đo mới. Android lên lịch cập nhật nền khoảng 30 phút một lần và có thể trì hoãn để tiết kiệm pin. Widget dùng quyền chỉ đọc gắn với phiên nhân viên. Khi hết phiên, chạm vào widget để đăng nhập lại. Đăng xuất sẽ ẩn số đo trên các widget của app.

Trên giả lập, app mặc định kết nối tới `http://10.0.2.2:8180`. Bản nâng cấp tiếp tục dùng địa chỉ đã lưu. Để đặt máy chủ khi cài APK demo lên điện thoại, chạy `.\scripts\Android.ps1 -Device <mã-thiết-bị> -ServerUrl http://192.168.1.20:8180` từ thư mục gốc và thay IP bằng địa chỉ backend. Dùng `-Port 8180` để kết nối qua USB.

Mở thư mục `android` trong Android Studio, cài Android SDK 37, build app. Hoặc:

```powershell
cd D:\AgriCard\android
$env:JAVA_HOME='D:\SmartCard\tools\jdk-25.0.5+8'
$env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"
.\gradlew.bat :app:assembleDebug
```

Gradle daemon toolchain 21 được wrapper tự tải nếu cần. APK tại `app/build/outputs/apk/debug/app-debug.apk`. Backend/Docker phải chạy, Android không chứa database hay simulator. Máy chỉ build app cần JDK/Android SDK, không bắt buộc SDK thẻ.

## Kiểm thử giao diện thật

NativeFlowTest dùng UIAutomator trên emulator: sai/đúng login, kết nối đến máy chủ đã cấu hình khi cài, chọn ảnh qua Android document picker, ngày sinh, Unicode họ tên, PIN mismatch, gửi hồ sơ, yêu cầu bổ sung và gửi lại, admin cấp thẻ qua API thật, xem thẻ/ảnh, đổi mật khẩu và login lại, lỗi kết nối. Các bước admin dùng API để điều khiển trạng thái; thao tác nhân viên chạy trên native UI.

Test mặc định backend Docker cổng 8181, card đã cấu hình, SQL demo có admin và group 1. Chỉ rõ emulator để không chạy nhầm điện thoại cá nhân:

```powershell
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest
$adb="$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
& $adb -s emulator-5580 reverse tcp:8181 tcp:8181
& $adb -s emulator-5580 install -r .\app\build\outputs\apk\debug\app-debug.apk
& $adb -s emulator-5580 install -r .\app\build\outputs\apk\androidTest\debug\app-debug-androidTest.apk
& $adb -s emulator-5580 shell am instrument -w -r -e class vn.agricard.mobile.NativeFlowTest vn.agricard.mobile.test/androidx.test.runner.AndroidJUnitRunner
```

Phải thấy `OK (1 test)` mới tính là pass. Không coi exit code adb 0 là đủ: instrumentation có thể báo fail bên trong stdout. Test tạo user kt_… và ảnh test; không xóa user/database. API 37 cần ACCESS_LOCAL_NETWORK. Screenshot test nằm trong Android external files của app.
