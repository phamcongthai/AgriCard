# AgriCard — nhánh bảo mật (`security-branch`)

Hệ thống quản lý một nông trại có nhiều area. Nhân viên đăng ký trên Android, admin duyệt trên web, điện thoại NFC ghi hồ sơ mã hóa vào **thẻ NTAG215 vật lý**, kiosk đọc thẻ + PIN rồi kiểm tra quyền trước khi điều khiển thiết bị. Nhánh `main` vẫn là bài **Java Card applet/thẻ ảo** của môn thẻ. Hai nhánh dùng mô hình thẻ khác nhau.

```mermaid
flowchart LR
  E[Android nhân viên Kotlin] -->|HTTPS| B[Render Spring Boot API]
  A[Vercel web admin] -->|HTTPS| B
  K[Android kiosk + cấp thẻ Kotlin] -->|HTTPS| B
  K <-->|NDEF| N[NTAG215 vật lý]
  B -->|TLS| P[Supabase PostgreSQL]
  B <-->|MQTT/TLS| M[HiveMQ Cloud]
  M <-->|MQTT| H[ESP32 của nhóm]
```

![Màn hình đăng nhập web admin hiện tại](docs/images/cloud-admin-login.png)

| Thành phần | Nền tảng | Thư mục repo | Cập nhật |
|---|---|---|---|
| Web admin React/Vite | Vercel | `frontend/` | Theo commit `security-branch`, Root Directory `frontend` |
| API Spring Boot + MQTT | Render web service **always-on** | `backend/`; Dockerfile `docker/cloud-backend.Dockerfile` | Blueprint `render.yaml` ở gốc |
| PostgreSQL | Supabase | `backend/src/main/resources/schema.sql` | API tự tạo bảng; bản SQL bàn giao `database/001-schema.sql` |
| Android nhân viên | APK trên điện thoại | `android/app/`, `android/shared/` | Build APK mới rồi cài |
| Android kiosk + cấp thẻ | APK trên **cùng điện thoại có NFC** | `android/kiosk/`, `android/shared/` | Build APK mới rồi cài; hai biểu tượng launcher |
| MQTT | HiveMQ Cloud | Cấu hình Render/ESP32 | Broker không nằm trong repo |
| Thẻ | NTAG215, 13,56 MHz, NDEF | Android ghi bản ghi | Cần thẻ thật để thử RF |

Không triển khai Oracle Java Card Simulator, Firebase hay máy chủ local trên nhánh này. Phần cứng ESP32 do thành viên khác tích hợp theo [handoff phần cứng](docs/HARDWARE-HANDOFF.md).

## Luồng demo

1. Admin tạo tài khoản nhân viên và bộ quyền theo ma trận area × thao tác.
2. Nhân viên dùng app Kotlin gửi họ tên, ngày sinh, CCCD, ảnh và PIN. Ảnh chỉ ở backend/DB, **không ghi lên NTAG215**. PIN chỉ lưu dạng BCrypt kèm pepper ở backend, **không ghi lên thẻ**.
3. Admin duyệt, chọn bộ quyền, bấm cấp. Thẻ chuyển `PENDING_WRITE`.
4. Admin mở biểu tượng **AgriCard Cấp thẻ** trên điện thoại NFC, đăng nhập, chọn hồ sơ, chạm NTAG215 để ghi, rời thẻ và chạm lại để đọc đối chiếu. Backend mới đánh dấu `ACTIVE`.
5. Kiosk đọc thẻ và yêu cầu PIN. Backend giải mã AES-256-GCM, so với bản ghi phát hành, kiểm tra PIN/trạng thái/quyền. Sai PIN 3 lần thì khóa; admin thu hồi và cấp lại.
6. Lệnh điều khiển cần xác thực sinh trắc học trên app nhân viên hoặc thẻ tại kiosk. Backend kiểm tra quyền, nonce rồi gửi MQTT gắn HMAC/sequence/expiry. ESP32 phải xác minh các trường này và gửi ACK.

**Giới hạn:** NTAG215 mã hóa dữ liệu nhưng bản ghi NDEF có thể sao chép nguyên byte. Hệ thống **chưa chống clone thẻ**. Backend cũng không tự chứng minh thao tác RF: ứng dụng Android báo lại kết quả ghi/đọc. Test trên máy dev mới kiểm chứng API, build APK và mã hóa; RF/điện thoại/ESP32 thật cần kiểm tra khi có thiết bị.

## Triển khai và kiểm thử

Làm theo [CLOUD-DEPLOY.md](docs/CLOUD-DEPLOY.md) để tạo Supabase, HiveMQ Cloud, Render và Vercel đúng thứ tự. [Handofff.md](Handofff.md) nêu điểm vào mã nguồn và biến môi trường; [TESTING.md](docs/TESTING.md) ghi kết quả và giới hạn kiểm thử. Không commit khóa, mật khẩu, file `.env` hoặc dữ liệu thật.

```powershell
cd D:\AgriCard-security\backend
$env:JAVA_HOME='D:\SmartCard\tools\jdk-25.0.5+8'
& 'D:\SmartCard\tools\apache-maven-3.9.16\bin\mvn.cmd' test
cd ..\frontend
& 'C:\Program Files\nodejs\npm.cmd' ci
& 'C:\Program Files\nodejs\npm.cmd' run build
cd ..\android
$env:ANDROID_HOME=Join-Path $env:LOCALAPPDATA 'Android\Sdk'
.\gradlew.bat :app:assembleDebug :kiosk:assembleDebug
```

Các tài liệu `docs/CARD-CRYPTO-*` về Oracle applet chỉ áp dụng cho `main`.
