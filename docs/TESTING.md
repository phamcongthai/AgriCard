# Kết quả kiểm thử `security-branch` (10/12/2026)

| Hạng mục | Kết quả trên máy dev | Giới hạn |
|---|---|---|
| Backend `mvn clean test package` | **PASS**: 14 unit tests, jar build | Mockito có cảnh báo JDK 25 về dynamic agent, không làm test fail |
| API + PostgreSQL 17 cô lập | **PASS**: tạo NV/hồ sơ, cấp bản ghi AES-GCM, kiểm tra/inspect, từ chối bản ghi bị sửa, PIN sai/đổi, khóa sau 3 lần, thu hồi | `/complete` được smoke test gọi như Android; không chứng minh ghi RF |
| DB dữ liệu nhạy cảm | **PASS**: `cccd` masked, `photo`/`pin_cipher` cũ rỗng, `*_cipher` có ciphertext, `pin_hash` BCrypt | Dữ liệu thử giả |
| CORS | **PASS**: preflight origin được cấp trả `Access-Control-Allow-Origin` đúng origin | Chưa thử URL Vercel thật |
| Web admin Vite | **PASS**: production build, Playwright đăng nhập/chuyển trang với API mock; screenshot [đăng nhập](images/cloud-admin-login.png) | Chưa thử trên Vercel thật |
| Android Kotlin | **PASS**: hai APK debug/release build; R8 release; instrumentation trên emulator API 37: app nhân viên 2/2, kiosk/issuer 3/3 | Emulator không mô phỏng NTAG215 thật; release APK chưa ký bằng khóa của nhóm |
| Docker runtime JRE 21 | **PASS**: đóng gói jar vào image Temurin 21, container khởi động với PostgreSQL cô lập, `/api/health=UP`, smoke test API qua container PASS | Dockerfile runtime tạm dùng để test đã xóa sau kiểm tra |
| Docker cloud image hai giai đoạn | **CHƯA XÁC MINH BUILD TOÀN BỘ**: base images đã tải nhưng Maven trong Docker không phân giải DNS `repo.maven.apache.org` ở bước tải dependency | Jar host và runtime JRE 21 đã qua; cần để Render CI build và kiểm tra log, hoặc retry khi mạng Docker ổn |
| NFC vật lý, HiveMQ Cloud, ESP32 | **CHƯA KIỂM THỬ** | Chưa có thẻ/điện thoại/cluster/firmware/credential trong phiên này |

Lệnh kiểm tra lại: `mvn clean test package` trong `backend`; `npm run build` và `npm run test:e2e` trong `frontend`; `gradlew :app:assembleRelease :kiosk:assembleRelease` và `gradlew :app:connectedDebugAndroidTest :kiosk:connectedDebugAndroidTest` trong `android` (cần emulator/điện thoại, Android SDK, Chrome cho Playwright). `scripts/Test-Nfc-Api.py` **chỉ chạy trên DB dùng một lần** vì nó tạo user và đổi trạng thái thẻ. Không dùng để test Supabase đang chứa dữ liệu thật.
