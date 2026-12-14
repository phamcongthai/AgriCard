# Ngữ cảnh trao đổi và triển khai AgriCard

Cập nhật theo lần kiểm tra gần nhất trong chat ngày **11/12/2026**. Repo nằm tại `D:\AgriCard`. Người dùng đang chuẩn bị bài demo môn **An toàn bảo mật** qua Internet vì giảng viên yêu cầu hệ thống chạy ngoài `localhost`. Nhóm chọn triển khai backend theo hướng **Render Free**.

## Hai nhánh Git

| Nhánh | Phạm vi |
|---|---|
| `main` (`fc6a642`) | Bài môn **Thẻ thông minh**. Java Card ảo trên Oracle Simulator, AES-GCM trong applet, RSA-2048 để xác thực thẻ và `OwnerPIN`. Chạy cục bộ, có MQTT tùy chọn. |
| `security-branch` (`556b305`) | Bài môn **An toàn bảo mật**. Thẻ NTAG215 vật lý, web admin React/Vite, Android Kotlin, Spring Boot, PostgreSQL và MQTT/TLS. Đây là nhánh dùng để triển khai cloud và build APK. |

Khi đối chiếu, `security-branch` có thêm 8 commit so với `main`. Checkout hiện tại là `security-branch`.

## Trạng thái triển khai đã xác minh trong chat

| Thành phần | Kết quả |
|---|---|
| Web admin | [Vercel `/admin`](https://agricard-security-web.vercel.app/admin). Cả `/` và `/admin` trả HTTP 200 và mở cùng cổng quản trị. Ảnh của người dùng xác nhận đã đăng nhập với vai trò quản trị viên và mở được mục **Nhân viên**. |
| Repo frontend trên Vercel | Do không import trực tiếp repo gốc, người dùng dùng màn hình Clone của Vercel để lấy `phamcongthai/AgriCard` ở `security-branch` vào repo riêng tư `duong4444/agricard-security-web`. Vercel theo dõi repo mới. Root Directory là `frontend`, cài bằng `npm ci`, build bằng `npm run build`, output `dist`. |
| Backend Render | [API `/api/health`](https://agricard-api.onrender.com/api/health) trả HTTP 200, `status: UP`, `database: PostgreSQL 17.12` và `mode: VIEW_ONLY_NO_MQTT`. Hướng triển khai là Web Service Docker với `./docker/cloud-backend.Dockerfile` và health path `/api/health`. |
| Kết nối Vercel → Render | Bản web đã nhúng `VITE_API_BASE_URL=https://agricard-api.onrender.com`. Lần kiểm tra CORS cuối trả HTTP 200 và cho phép origin `https://agricard-security-web.vercel.app`. Lỗi `403 Invalid CORS request` trước đó đã được xử lý. |
| PostgreSQL | Backend truy vấn được DB cloud qua `/api/health`. Hướng dẫn triển khai dùng Supabase Session pooler qua JDBC và TLS. Cài đặt SSL enforcement và Data API trong Dashboard cần được xác nhận riêng nếu dùng làm bằng chứng báo cáo. |
| Android | Có hai APK debug trong thư mục build. Lần kiểm tra gần nhất thấy cả hai có địa chỉ `10.0.2.2:8180` và chưa thấy URL Render trong APK. Còn bước build/cấu hình cho cloud, cài trên điện thoại thật và thử qua 4G/5G. |
| Thiết bị | API đang ở chế độ xem vì chưa cấu hình MQTT. Luồng NFC vật lý, sinh trắc học trên điện thoại thật và ESP32 gửi ACK còn chờ kiểm thử đầu cuối. |

Các biến môi trường backend nằm trên Render gồm `AGRI_DB_URL`, `AGRI_DB_USER`, `AGRI_DB_PASSWORD`, `AGRI_MASTER_KEY`, `AGRI_NFC_KEY`, `AGRI_PIN_PEPPER`, `AGRI_ADMIN_PASSWORD` và `AGRI_WEB_ORIGIN`. Khi sửa `AGRI_WEB_ORIGIN`, dùng origin Vercel chính xác, bỏ `/admin` và dấu `/` cuối, rồi chọn **Save and deploy**. Khi sửa `VITE_API_BASE_URL`, tạo deployment Vercel mới để Vite nhúng giá trị vào bản build.

## Luồng nghiệp vụ và bảo mật đã trao đổi

1. Admin tạo tài khoản và nhóm quyền theo khu vực. Nhân viên đăng nhập app, gửi hồ sơ, ảnh và PIN. Admin duyệt trên web và chọn bộ quyền.
2. Admin dùng **AgriCard Cấp thẻ** để chạm NTAG215 lần đầu và ghi bản ghi NDEF đã mã hóa. Nhấc thẻ ra và chạm lại để đọc đối chiếu. Backend chuyển thẻ từ `PENDING_WRITE` sang `ACTIVE` sau khi app báo đã ghi và đọc lại thành công.
3. Tại **AgriCard Kiosk**, nhân viên chạm thẻ và nhập PIN để mở phiên. Sai PIN 3 lần sẽ khóa thẻ. Nếu người nhặt được thẻ và biết đúng PIN, họ có thể dùng quyền kiosk của chủ thẻ khi thẻ còn hiệu lực. Admin có thể thu hồi thẻ.
4. Trên **AgriCard Nhân viên**, đăng ký sinh trắc học trong mục **Tài khoản** bằng mật khẩu và xác thực Android. Khi gửi từng lệnh điều khiển, Android dùng khóa ECDSA P-256 trong Keystore để ký thử thách. Backend kiểm tra quyền, chữ ký và thử thách 60 giây dùng một lần, gắn với tài khoản, phiên và tham số lệnh.
5. Khi có MQTT, backend gửi lệnh qua TLS với HMAC-SHA256, số thứ tự và hạn lệnh. `SENT` là đã gửi. `SUCCESS` yêu cầu ACK hợp lệ từ thiết bị.

CCCD đầy đủ và ảnh lưu dạng mã hóa AES-256-GCM trong DB. Cột `cccd` giữ 4 số cuối. Mật khẩu và PIN lưu dạng băm BCrypt, PIN kết hợp thêm pepper. Khóa AES cho DB và NFC là hai giá trị riêng. NTAG215 cho phép sao chép nguyên bản ghi NDEF. Mã hóa bảo vệ nội dung trên thẻ, còn việc ghi và đọc RF được backend xác nhận dựa trên báo cáo của app Android.

Schema có 16 bảng theo mã nguồn gồm `app_users`, `permission_groups`, `permission_entries`, `card_requests`, `cards`, `areas`, `devices`, `sensors`, `sensor_readings`, `action_logs`, `biometric_keys`, `security_challenges`, `command_nonces`, `mqtt_sequences`, `device_heartbeats` và `schema_migrations`. Backend tạo `schema_migrations` lúc khởi động. Phiên đăng nhập được giữ trong RAM backend.

## Việc tiếp theo cho buổi demo

1. Build hai APK từ `security-branch`. Máy đã có JDK 21, Android SDK và `adb`.

   ```powershell
   Set-Location D:\AgriCard\android
   .\gradlew.bat :app:assembleDebug :kiosk:assembleDebug "-PagriApiBaseUrl=https://agricard-api.onrender.com"
   ```

   File đầu ra là `android/app/build/outputs/apk/debug/app-debug.apk` và `android/kiosk/build/outputs/apk/debug/kiosk-debug.apk`. Tham số Gradle đặt URL cho kiosk và app cấp thẻ. Với APK nhân viên debug, vào **Máy chủ** và nhập `https://agricard-api.onrender.com`.

2. Cài APK lên điện thoại Android có NFC và sinh trắc học. Tắt Wi-Fi, dùng 4G/5G. Đăng nhập app nhân viên, gửi một hồ sơ giả, đối chiếu hồ sơ trên web rồi thử cấp thẻ, đọc lại và đăng nhập kiosk.
3. Nếu trình diễn điều khiển thật, cấu hình HiveMQ Cloud TLS và firmware ESP32 theo giao thức repo. Xác nhận thiết bị online, thực thi lệnh và gửi ACK trước khi báo phần điều khiển đã hoạt động.

Tài liệu kỹ thuật trong repo gồm [hướng dẫn cloud](docs/CLOUD-DEPLOY.md), [báo cáo kiểm thử](docs/TESTING.md), [schema backend](backend/src/main/resources/schema.sql), [giao thức MQTT](docs/MQTT-PROTOCOL.md) và [bàn giao ESP32](docs/HARDWARE-HANDOFF.md).
