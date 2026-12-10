> ARCHIVED LOCAL/ORACLE FLOW: This document predates the NTAG215 cloud deployment. Follow README.md, Handofff.md and docs/CLOUD-DEPLOY.md for current security-branch steps.

# Báo cáo triển khai bảo mật — AgriCard

Ngày kiểm thử: 06/12/2026. Nhánh: `security-branch`; bản nền so sánh: `main` tại `889913d`. Phạm vi nghiệm thu là phần mềm, Oracle Simulator và thiết bị MQTT giả lập. Chưa nghiệm thu ESP32/NFC vật lý.

## Đã triển khai

- Kotlin: điều khiển các area được cấp (ON/OFF/tưới hẹn giờ/AUTO), thông số và lịch sử; ký từng lệnh bằng BiometricPrompt CryptoObject và khóa Keystore.
- Keystore + AES-256-GCM cho cấu hình cần lưu; không dùng EncryptedSharedPreferences đã deprecated. Token chỉ RAM; không nhúng mật khẩu MQTT hay demo account vào APK runtime.
- Backend: xác minh chữ ký, challenge 60 giây dùng một lần gắn user/phiên/tham số, kiểm quyền, nonce lệnh kiosk, rate limit và audit.
- HTTPS và MQTT TLS/mTLS; ACL riêng theo danh tính thiết bị. Lệnh HMAC + seq bền vững + expiry; chỉ báo SUCCESS sau ACK hợp lệ, có timeout/offline.
- Thẻ ảo: khóa AES riêng từng thẻ, random challenge-response sau PIN; ảnh JPEG vẫn lưu/đọc thực tế qua APDU. Thẻ cũ phải cấp lại, không âm thầm hạ xuống PIN-only.
- Manifest/backup rules/FLAG_SECURE, widget Explicit PendingIntent IMMUTABLE, R8 release và kiểm tra debugger/su cơ bản.
- Bộ đặc tả và handoff firmware cho người giữ phần cứng, STRIDE và hướng dẫn mở code so với main.

## Bằng chứng kiểm thử

| Nhóm | Kết quả | Bằng chứng trong repo |
|---|---|---|
| Backend | 12 unit tests (7 nền + 5 bảo mật), không fail | `CoreTest.java`, `SecurityTest.java`; Maven/Surefire |
| Giao thức simulator | 10 unit tests | `security/device-simulator/test_protocol.py` |
| HTTPS/API/thẻ/MQTT tích hợp | 17 kiểm tra, gồm lệnh ký, sửa lệnh, replay, expiry, quyền, tưới hẹn giờ và khóa PIN lần thứ ba | `test-results/security-integration.json` |
| Broker/thiết bị thực thi trong Docker | 8 kiểm tra TLS, ACL, MAC, replay và reboot | `test-results/security-mqtt.json` |
| Vận hành | 9 kiểm tra timeout ACK, offline, tự động, phục hồi và rate limit | `test-results/security-operations.json` |
| PKI | 3 kiểm tra tạo mới, X.509 nghiêm ngặt và bảo toàn khóa khi renew | `test-results/security-pki.json` |
| Kotlin bảo mật | 2 instrumentation tests, Keystore thật của emulator + BiometricPrompt + HTTPS/MQTT + widget RemoteViews | `test-results/security-android.txt` |
| Kotlin hồi quy | 1 workflow hồ sơ, ảnh, cấp thẻ, mật khẩu và lỗi mạng trên HTTPS | `test-results/security-native-regression.txt` |
| Web admin/kiosk | 6 kiểm tra, ACK của đúng lệnh mới, không dùng ACK lịch sử để kết luận | `test-results/security-web.json` |
| Thẻ demo | Cả 8 thẻ: ảnh JPEG đọc lại đúng, PIN + thử thách mật mã thành công | `test-results/security-demo-cards.json` |
| Release APK | R8 build/lint và 4 kiểm tra artefact (obfuscation, CA/khóa, mật khẩu, Manifest) | `test-results/security-release.json` |
| Dependency | npm audit: 0; pip-audit đối với requirements PKI: 0 lỗ hổng đã biết tại thời điểm chạy | `test-results/security-npm-audit.json`, `security-python-audit.json` |

Số trong bảng là từng nhóm kiểm tra/luồng, không phải phần trăm code coverage hoặc chứng nhận không còn lỗ hổng. Các test tạo dữ liệu demo riêng và giữ lại để xem; không xóa dữ liệu người dùng.

API test dùng EC key phần mềm để thử verifier; kiểm thử sinh trắc học được thực hiện riêng trên emulator có fingerprint đã đăng ký, không dùng một boolean giả làm bằng chứng. Kiểm thử widget render RemoteViews và mở app/xác thực, chưa kiểm thử cách bố trí widget trên mọi launcher/OEM.

## Cách mở và bàn giao

- Đọc [SECURITY.md](SECURITY.md) để setup và chạy `https://localhost:8443/admin`, `/kiosk`, app Kotlin qua HTTPS.
- App: `1.2.0-security`. APK debug chạy demo nằm tại `dist/AgriCard-Security-Debug.apk`; release R8 **chưa ký để phân phối** tại `dist/AgriCard-Security-Release-Unsigned.apk`. `dist` không đưa lên Git; máy bạn build lại theo tài liệu.
- Spring Boot 3.5.16; Vite 7.3.8; Playwright 1.65.2; cryptography 50.0.0 cho PKI; Paho Java 1.2.5/Python 2.1.0; Oracle Java Card 26.0. Có lockfile/requirements và Docker Compose.
- Git không chứa data, private key, master key hoặc EEPROM. Máy đích tạo bí mật riêng; chỉ chuyển bí mật từng thiết bị qua kênh riêng khi tích hợp firmware.
- [SECURITY-COMPARE.md](SECURITY-COMPARE.md): yêu cầu → file/phương thức → cách trình bày. [HARDWARE-HANDOFF.md](HARDWARE-HANDOFF.md) và [MQTT-PROTOCOL.md](MQTT-PROTOCOL.md): người phụ trách phần cứng làm theo.

## Giới hạn chưa hoàn thành trong phạm vi thiết bị thật

- Chưa quét NFC RF; Oracle Simulator giao tiếp qua bridge. Chưa chạy firmware trên ESP32 và chưa thử relay/bơm thật.
- Chưa hardware key attestation/Play Integrity: server tin khóa đăng ký sau xác nhận mật khẩu và proof-of-possession, chưa chứng thực nguồn gốc phần cứng của khóa đó.
- APK release được build/kiểm tra, chưa cài và pentest trên điện thoại vật lý; chưa khẳng định TEE/StrongBox trên thiết bị thật.
- R8/root/debug checks chỉ là lớp bổ sung; log DB chưa chống DBA sửa, khóa demo chưa có HSM/rotation tự động, SCP03 vẫn dùng simulator demo keys.
- Audit dependency frontend/Python không bao phủ mọi thư viện Java, image Docker và firmware. Không tuyên bố đáp ứng toàn bộ OWASP/MASVS hoặc bảo mật tuyệt đối.

![Kiến trúc](images/security-architecture.svg)

![Kiosk và MQTT ACK](images/security-kiosk-mqtt.png)

<img src="images/security-kotlin-ack.png" width="300" alt="Kotlin điều khiển qua sinh trắc học và MQTT" />
