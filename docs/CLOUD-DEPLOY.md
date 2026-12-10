# Triển khai AgriCard `security-branch` (không dùng máy chủ local)

Thứ tự: **Supabase → Render → Vercel → hai APK Android → HiveMQ/ESP32 → thẻ NTAG215**. Dùng branch `security-branch` cho cả Vercel và Render; `main` là bài Java Card ảo khác. Chưa có tài khoản/dịch vụ/thiết bị của nhóm trong repo, nên người triển khai phải tạo chúng và nhập bí mật trên dashboard, không đưa bí mật vào Git.

## 1. Supabase PostgreSQL

Tạo project PostgreSQL riêng. Trong trang Connect chọn **Session pooler** nếu Render không dùng được kết nối direct IPv6. Lấy host/port/database/user/password từ dashboard. Bật SSL enforcement trong Supabase. Đặt Render env `AGRI_DB_URL` dạng `jdbc:postgresql://<host>:<port>/<database>?sslmode=require`, `AGRI_DB_USER`, `AGRI_DB_PASSWORD` riêng; không đưa `postgres://` URI thẳng vào JDBC. Dùng DB role chỉ cho ứng dụng nếu nhóm có thời gian cấu hình quyền; đừng phát `service_role` hay DB password cho Vercel/Android.

`backend/src/main/resources/schema.sql` tự chạy khi API khởi động (`spring.sql.init.mode=always`), an toàn khi chạy lại nhờ `IF NOT EXISTS`. Bản bàn giao cùng nội dung: `database/001-schema.sql`. **Không chạy** `database/002-demo.sql`, `003-*` hoặc script seed của nhánh Java Card trên Supabase này. Kiểm tra bảng `app_users`, `card_requests`, `cards`, `areas`, `permission_entries`, `devices`, `action_logs` sau lần đầu deploy. Tạo bản sao lưu Supabase theo chính sách của nhóm.

## 2. Render API

Trong Render tạo **Blueprint** từ repo GitHub, branch `security-branch`, file `render.yaml` ở gốc. Blueprint dùng Docker context gốc và `docker/cloud-backend.Dockerfile`, health path `/api/health`. Chọn gói **always-on** cho demo có MQTT; dịch vụ ngủ sẽ ngắt MQTT và trễ phiên kiosk. Không cần persistent disk, Oracle SDK hay container PostgreSQL local.

Nhập các biến `sync: false` được hỏi khi tạo Blueprint:

| Biến | Giá trị |
|---|---|
| `AGRI_DB_URL`, `AGRI_DB_USER`, `AGRI_DB_PASSWORD` | Từ Supabase như trên |
| `AGRI_MASTER_KEY` | 32 byte ngẫu nhiên dạng 64 hex, mã hóa dữ liệu DB |
| `AGRI_NFC_KEY` | 32 byte ngẫu nhiên dạng 64 hex **khác** master, mã hóa NDEF |
| `AGRI_PIN_PEPPER` | 32 byte ngẫu nhiên dạng 64 hex **khác** hai khóa, kết hợp BCrypt PIN |
| `AGRI_ADMIN_PASSWORD` | Mật khẩu admin mạnh, không dùng mật khẩu demo |
| `AGRI_WEB_ORIGIN` | Origin Vercel đúng chính xác, ví dụ `https://agricard.vercel.app` |

Tạo ba khóa trên PowerShell, chạy ba lần và cất riêng theo tên biến (không commit):

```powershell
$bytes = New-Object byte[] 32
[System.Security.Cryptography.RandomNumberGenerator]::Fill($bytes)
[Convert]::ToHexString($bytes).ToLowerInvariant()
```

Giữ backup bí mật: đổi/mất `AGRI_MASTER_KEY` làm mất khả năng giải mã hồ sơ DB, đổi/mất `AGRI_NFC_KEY` làm thẻ đã cấp không đọc được, đổi/mất pepper làm PIN cũ không khớp. `PORT` do Render cấp; backend dùng nó. Khi chạy, mở `https://<render-host>/api/health`, phải thấy `status=UP`. Render chỉ host API; app React không nằm trong image này. Nếu thêm biến sau khi Blueprint đã tạo, nhập trực tiếp trong Dashboard (Render không hỏi lại `sync: false`).

## 3. Vercel web admin

Import cùng repo, chọn branch Production `security-branch`, **Root Directory `frontend`**, Framework Preset Vite, Install `npm ci`, Build `npm run build`, Output `dist`. Đặt `VITE_API_BASE_URL=https://<render-host>` (origin, không có `/api`, không có slash cuối). `frontend/vercel.json` rewrite `/admin` cho SPA. Deploy lại sau khi đặt biến Vite vì biến được nhúng lúc build. Mở URL admin và đăng nhập `admin` với mật khẩu Render. Đổi `AGRI_WEB_ORIGIN` trên Render thành đúng origin Vercel thực tế; Vercel preview URL khác origin sẽ không qua CORS, cần môi trường preview riêng nếu muốn thử.

Mỗi host trỏ **cùng repo + cùng branch nhưng đúng Root Directory/Dockerfile**. Push mới vào `security-branch` tự build lại Vercel/Render nếu bật Auto Deploy; không xây lại hai APK tự động trừ khi nhóm thiết lập CI phân phối APK.

## 4. Hai APK Kotlin trên điện thoại NFC

Cần Android API 26+, hỗ trợ NFC-A/NDEF; bật NFC. App nhân viên `android/app` dùng server URL nhập trong màn hình cấu hình, URL release bắt buộc HTTPS. Kiosk `android/kiosk` có hai biểu tượng **AgriCard Kiosk** và **AgriCard Cấp thẻ**. Build với URL Render để kiosk có mặc định đúng:

```powershell
cd android
$env:JAVA_HOME='C:\path\to\jdk-21-or-newer'
$env:ANDROID_HOME=Join-Path $env:LOCALAPPDATA 'Android\Sdk'
.\gradlew.bat :app:assembleDebug :kiosk:assembleDebug -PagriApiBaseUrl=https://<render-host>
```

APK debug: `android/app/build/outputs/apk/debug/app-debug.apk` và `android/kiosk/build/outputs/apk/debug/kiosk-debug.apk`. Để bàn giao chính thức, tạo **release signing key riêng**, build release và giữ khóa ký ngoài Git. Bản debug không phải bản phân phối chính thức. Có thể cài hai app trên cùng một điện thoại; khi chạm thẻ, mở đúng app đang dùng. Web admin không tự ghi NFC: dùng biểu tượng cấp thẻ trên điện thoại. NTAG215 cần dung lượng NDEF tối thiểu cho bản ghi (API giới hạn 450 ký tự); điện thoại từ chối thẻ không đủ dung lượng/khóa ghi.

## 5. HiveMQ Cloud và ESP32

Tạo cluster HiveMQ Cloud TLS port 8883 và credential backend. Trong Render thêm `AGRI_MQTT_URI=ssl://<host>:8883`, `AGRI_MQTT_USERNAME`, `AGRI_MQTT_PASSWORD`, `AGRI_DEVICE_CONFIG_JSON` ví dụ `{"1":{"key":"<64-hex-random>"},"2":{"key":"<another-64-hex>"}}`. Mỗi số là **device ID trong DB**, mỗi khóa HMAC phải khác nhau. Không đưa broker credential/khóa vào APK. Cấu hình credential/ACL thiết bị theo khả năng gói HiveMQ và kiểm tra thủ công topic quyền truy cập. Firmware của bạn cùng nhóm phải theo [giao thức MQTT v1](MQTT-PROTOCOL.md) và [handoff phần cứng](HARDWARE-HANDOFF.md). Nếu chưa có cluster/ESP32, bỏ bốn env MQTT; UI/đăng ký/cấp thẻ vẫn chạy nhưng lệnh thiết bị trả 503. Không coi sensor giả lập trước khi nối MQTT là dữ liệu thật.

## 6. Kiểm tra triển khai và giới hạn

1. `GET /api/health` qua HTTPS, kiểm tra Render log khởi động DB.
2. Web admin đăng nhập, tạo một tài khoản NV, một bộ quyền.
3. App NV gửi hồ sơ/PIN. DB chỉ có CCCD/ảnh dạng ciphertext ở cột `*_cipher`, PIN dạng `pin_hash`.
4. Admin cấp; app **Cấp thẻ** ghi NTAG215 và đọc lại; `ACTIVE` chỉ sau bước này. Dùng chức năng Inspect đọc thẻ thật và đối chiếu serial/họ tên/CCCD.
5. Kiosk chạm thẻ, nhập PIN, xem đúng area. Thử sai ba lần, thu hồi thẻ và xác nhận từ chối. Dùng thẻ trắng khác không được đăng nhập.
6. Khi có ESP32: thử lệnh hợp lệ → ACK → audit; thử sai HMAC, replay sequence, hết hạn, mất broker. Chưa có phần cứng không thể tuyên bố bước này đã qua.

NTAG215 không chống sao chép nguyên bản ghi NDEF. PIN và kiểm tra backend giảm tác động nhưng chưa thay thế thẻ có phần tử bảo mật/challenge-response. Tính năng cấp thẻ đang tin báo cáo ghi/đọc lại từ ứng dụng Android của admin; backend không đo được RF từ xa.

Nguồn cấu hình nền tảng: [Render Blueprint](https://render.com/docs/blueprint-spec), [Vercel monorepo](https://vercel.com/docs/monorepos), [Supabase kết nối Postgres](https://supabase.com/docs/guides/database/connecting-to-postgres).
