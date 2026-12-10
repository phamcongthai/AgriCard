> ARCHIVED LOCAL/ORACLE FLOW: This document predates the NTAG215 cloud deployment. Follow README.md, Handofff.md and docs/CLOUD-DEPLOY.md for current security-branch steps.

# Phase bảo mật — security-branch

## Chạy và phân biệt với main

`main` là bản chức năng nền. `security-branch` thêm bảo mật Android, API, thẻ ảo và giao tiếp thiết bị qua MQTT. Dùng **stack riêng** để không đổi DB/EEPROM của bản nền:

```powershell
cd D:\AgriCard
git switch security-branch
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\Security-Setup.ps1
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\Security-Card.ps1 -SmartCardHome D:\SmartCard
.\tools\security-venv\Scripts\python.exe security/seed-demo.py
```

Cần Docker Desktop Linux containers; Python 3.11+ cho bước tạo PKI (dependency cài vào `tools/security-venv`); Oracle Tools/Simulator 26.0 và JDK theo hướng dẫn nền cho thẻ. Android Studio/SDK để build app. `Security-Setup` không tự cài Docker/Python/Oracle. Nếu đã có môi trường, script giữ nguyên khóa và dữ liệu.

- Web: `https://localhost:8443/admin` và `/kiosk`. HTTP localhost:8080 chỉ chuyển hướng sang HTTPS.
- MQTT: localhost:8883, bắt buộc TLS và chứng chỉ client; không mở MQTT bản rõ.
- PostgreSQL và backend không publish cổng trực tiếp ra host.
- Oracle Simulator riêng: 19095; EEPROM `data/security-card`, không dùng EEPROM của main.
- PostgreSQL volume `agricard-security_security-pg`; trạng thái/bộ đếm từng thiết bị nằm trong volume riêng.
- Demo vẫn dùng tài khoản trong SQL nền. Đổi mật khẩu demo trước khi dùng ngoài môi trường học tập.

Chứng chỉ demo do CA riêng `data/security/ca.crt` ký. Browser chưa tin CA sẽ cảnh báo; không tắt kiểm tra chứng chỉ trong code ứng dụng. Có thể nhập **CA công khai này** vào kho tin cậy Current User của máy demo; chỉ làm trên máy do bạn quản lý và xóa chứng chỉ đó khi kết thúc. Không nhập/chia sẻ private key. Triển khai thực tế dùng tên miền và chứng chỉ được thiết bị tin cậy.

Sau lần rebuild/recreate backend, restart frontend nếu Nginx còn giữ IP upstream cũ:

```powershell
docker compose --env-file data/security/security.env -f compose.security.yaml restart frontend
```

## Android và sinh trắc học

Chạy Security-Setup trước rồi build debug. Gradle chỉ nhúng **CA công khai của máy demo** vào debug resources; khóa riêng không vào APK. APK release chỉ tin CA hệ thống, chặn HTTP và có R8. Khi đổi CA phải build/cài lại APK debug. Debug cho phép HTTP để tương thích kiểm thử cục bộ cũ; demo bảo mật sử dụng HTTPS.

```powershell
cd D:\AgriCard\android
$env:JAVA_HOME='D:\SmartCard\tools\jdk-25.0.5+8'
$env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"
.\gradlew.bat :app:assembleDebug :app:assembleRelease
# Với emulator đang chạy:
& "$env:ANDROID_HOME\platform-tools\adb.exe" reverse tcp:8443 tcp:8443
```

Trong app chọn Máy chủ `https://127.0.0.1:8443` khi dùng adb reverse, hoặc `https://10.0.2.2:8443` trên emulator. Điện thoại qua LAN cần tên/IP có trong SAN chứng chỉ và đường mạng phù hợp, không tự bỏ hostname verification.

Sau khi build, có thể mở `Open-Security-Android.cmd` để cài APK debug và đặt adb reverse 8443. Chọn URL HTTPS trong app như trên; script không nhúng thông tin đăng nhập vào Intent.

1. Thiết lập khóa màn hình và sinh trắc học mạnh trong Android Settings; emulator có thể đăng ký fingerprint rồi gửi sự kiện finger touch.
2. Đăng nhập tài khoản NV, vào Tài khoản → Đăng ký sinh trắc học, xác nhận mật khẩu và sinh trắc học.
3. Trang chủ → khu vực được cấp → Thông số và điều khiển. Mỗi lệnh cần một chữ ký mới sau BiometricPrompt.
4. Backend tạo challenge 60 giây, gắn user + phiên + toàn bộ tham số lệnh. Kiểm tra chữ ký ECDSA và tiêu thụ challenge một lần trước khi gửi MQTT.
5. Làm mới trạng thái/lịch sử để xem ACK. Không coi HTTP trả SENT là bơm đã bật.

Khóa ký EC P-256 không xuất khỏi Android Keystore, yêu cầu xác thực cho từng lần sử dụng và vô hiệu khi đăng ký sinh trắc học thay đổi. Thay vân tay cần đăng ký lại khóa ứng dụng. Một tài khoản hiện có một khóa đăng ký; đăng ký máy mới thay khóa máy cũ. Không có sinh trắc học mạnh thì chỉ xem trên app; dùng kiosk + thẻ ảo/PIN để thao tác theo quyền.

**Giới hạn quan trọng:** backend xác minh chữ ký của khóa đã đăng ký, chưa triển khai hardware key attestation/Play Integrity. Người biết mật khẩu có thể đăng ký một khóa khác từ client tự viết. Không tuyên bố backend đã chứng minh mọi chữ ký luôn đến từ phần cứng sinh trắc học thật. Emulator cũng không chứng minh TEE/StrongBox vật lý.

Widget AgriCard chỉ mở app bằng Explicit PendingIntent IMMUTABLE. Không chứa token/PIN và không gửi lệnh trực tiếp. Thêm widget từ màn hình chính Android. Receiver nội bộ không exported; launcher vẫn exported để mở ứng dụng.

## Lưu trữ và cấu hình APK

`SecureSettings.kt` dùng **Android Keystore + AES-256-GCM**, thay cho **EncryptedSharedPreferences đã deprecated**. Mỗi lần mã hóa tạo IV mới; AAD gắn mục đích dữ liệu; dữ liệu bị sửa phải giải mã thất bại. Hiện chỉ URL máy chủ cần lưu; không tự thêm MQTT password vào app vì broker chỉ phục vụ backend/thiết bị. Token chỉ ở RAM; mật khẩu/PIN không lưu vào preferences.

Android tắt backup và khai báo loại trừ cloud/device transfer; FLAG_SECURE bảo vệ màn hình hồ sơ/tài khoản/đăng nhập, màn hình thông số cho phép chụp để minh họa. Release làm rối bằng R8, bỏ log debug, chặn điều khiển khi phát hiện debugger hoặc một số dấu hiệu su phổ biến. Đây là kiểm tra bổ sung có thể bị vượt qua, không phải bảo đảm chống dịch ngược/root tuyệt đối.

Web token chuyển từ local/session storage sang RAM: reload tab cần đăng nhập lại. Backend vẫn kiểm tra quyền và trạng thái tài khoản/thẻ trên mỗi thao tác. Rate limit cơ bản cho login/enroll/challenge, body limit, no-store, nosniff và chống nhúng iframe. Khi chạy qua Nginx, giới hạn IP hiện áp dụng chung cho proxy; không tin X-Forwarded-For do client tự gửi. Cần tinh chỉnh trusted proxy/per-account quotas nếu triển khai nhiều người dùng thực.

## Thẻ Java Card ảo

Package mới `F04147524902`, class AID `F0414752490201` tránh ghi đè package cũ. Mỗi thẻ được cấp một khóa AES-128 ngẫu nhiên riêng sau VERIFY PIN; khóa chỉ nạp một lần. DB giữ khóa mã hóa bằng Vault, không trả qua API.

Kiosk đăng nhập: backend sinh challenge ngẫu nhiên **đúng 32 byte** → bridge VERIFY PIN → applet INS 60 tính AES CBC-MAC → backend kiểm tra MAC bằng so sánh thời gian hằng → kiểm tra hồ sơ/trạng thái/quyền → tạo phiên kiosk. CBC-MAC chỉ dùng cho đầu vào độ dài cố định 32 byte, không tái dùng cho bản tin độ dài tùy ý. PIN vẫn khóa sau ba lần sai. Thẻ cũ không có khóa bị từ chối với hướng dẫn cấp lại; không xóa thẻ cũ hay âm thầm hạ xuống PIN-only.

Đây là xác thực thẻ qua bridge/Oracle Simulator, **không phải NFC RF**. Provisioning Simulator vẫn dùng SCP03 demo keys của Oracle: chỉ dành cho môi trường học tập cục bộ, chưa là quy trình cá thể hóa thẻ sản xuất.

## MQTT và phần cứng

Đọc [HARDWARE-HANDOFF.md](HARDWARE-HANDOFF.md) và [MQTT-PROTOCOL.md](MQTT-PROTOCOL.md). TLS xác thực broker/client; ACL giới hạn topic; HMAC riêng cho từng thiết bị xác thực nội dung; bộ đếm bền vững + hạn lệnh chống phát lại. Backend chỉ cập nhật thành công sau ACK đã xác thực trong thời hạn.

Simulator Python minh họa relay, độ ẩm và auto; không mô phỏng vật lý chính xác. Người giữ phần cứng phải viết firmware theo đặc tả, xác nhận chính sách an toàn và cung cấp bằng chứng thử nghiệm thật.

## Kiểm thử và trình bày với cô

```powershell
cd D:\AgriCard
.\tools\security-venv\Scripts\python.exe -m unittest discover -s security/device-simulator -v
.\tools\security-venv\Scripts\python.exe security/test-integration.py
.\tools\security-venv\Scripts\python.exe security/test-mqtt.py
git diff --stat main...security-branch
git log --oneline main..security-branch
```

API integration dùng khóa EC phần mềm để thử verifier, không thay thế kiểm thử BiometricPrompt. Xem `SecurityNativeTest.kt` cho kiểm thử Android Keystore/UI/sinh trắc học thực sự trên emulator và kết quả tại `test-results/security-*`. Test tạo tài khoản/thẻ demo riêng trong security DB, không dọn/xóa dữ liệu nền. Không chạy test điều khiển tự động trên bơm thật.

Các lệnh kiểm tra thêm:

```powershell
.\tools\security-venv\Scripts\python.exe security/test-pki.py
.\tools\security-venv\Scripts\python.exe security/test-operations.py
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/Test-Security-Android.ps1 -Device emulator-5580
cd frontend
$env:NODE_EXTRA_CA_CERTS=(Resolve-Path ..\data\security\ca.crt).Path
node tests/security.mjs
npm.cmd audit
```

Android test cần fingerprint số 1 đã được đăng ký trên emulator, adb reverse 8443 và APK/test APK đã build. Script phát sự kiện fingerprint của emulator, không vượt enrollment hoặc thay thế Keystore bằng khóa giả. `test-pki.py` chỉ tạo/xóa thư mục PKI tạm dưới data; không đổi CA/khóa đang chạy. `test-operations.py` pause/stop device1 giả lập rồi phục hồi; không chạy khi đang demo điều khiển cùng thiết bị.

Dependency đã cập nhật trong nhánh: Spring Boot 3.5.16, Vite 7.3.8, Playwright 1.65.2, cryptography 50.0.0. Kết quả `npm audit` và `pip-audit -r security/setup-requirements.txt` có phạm vi tương ứng, không chứng minh mọi dependency Java, image Docker hoặc firmware đều không có CVE. Các mật khẩu demo chỉ nằm trong fixture SQL/script/test và cấu hình demo; không coi chúng là bí mật sản xuất. Backend runtime đã bỏ mật khẩu NV lưu cứng khi bootstrap.

Để dừng mà giữ dữ liệu:

```powershell
cd D:\AgriCard
docker compose --env-file data/security/security.env -f compose.security.yaml stop
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/Security-Card.ps1 -Stop
```

Khởi động lại bằng Security-Setup rồi Security-Card; không dùng `down -v`, không xóa data hoặc volume để reset môi trường. Giữ đồng bộ security DB + security.env + EEPROM + trạng thái/bộ đếm thiết bị khi sao lưu.

Đối chiếu thay đổi: [SECURITY-COMPARE.md](SECURITY-COMPARE.md). Phân tích mối đe dọa: [THREAT-MODEL.md](THREAT-MODEL.md). Chỉ ghi PASS khi có kết quả chạy; không tuyên bố tuân thủ toàn bộ OWASP hoặc đã kiểm thử phần cứng.

## Nguồn kỹ thuật

- [Android Keystore và sinh trắc học](https://developer.android.com/identity/sign-in/biometric-auth)
- [EncryptedSharedPreferences deprecated](https://developer.android.com/reference/kotlin/androidx/security/crypto/EncryptedSharedPreferences)
- [Network Security Config](https://developer.android.com/privacy-and-security/security-config)
- [PendingIntent](https://developer.android.com/privacy-and-security/risks/pending-intent)
- [Mosquitto TLS/ACL](https://mosquitto.org/man/mosquitto-conf-5.html)
- [OWASP MASVS/MASTG](https://mas.owasp.org/MASVS/)
