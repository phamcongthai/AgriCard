> ARCHIVED LOCAL/ORACLE FLOW: This document predates the NTAG215 cloud deployment. Follow README.md, Handofff.md and docs/CLOUD-DEPLOY.md for current security-branch steps.

# So với main: mở code nào để giải thích?

| Vấn đề | Main | Security branch — điểm mở code |
|---|---|---|
| Lưu cấu hình Android | Preferences URL bản rõ | `SecureSettings.kt`: AES-GCM, IV mới, AAD, khóa Keystore; thay EncryptedSharedPreferences đã deprecated |
| Xác thực bổ sung | Chưa có trên Android | `BiometricSigner.kt`: P-256, auth-per-use, CryptoObject Signature; `SecurityApi.java`: đăng ký khóa và challenge |
| Chặn bỏ qua UI xác thực | Chưa có proof | `Api.authorizeCommand`: kiểm user/phiên/tham số/chữ ký, tiêu thụ challenge một lần |
| Android điều khiển | Chỉ kiosk | `MainActivity.showArea/secureCommand`: thông số, quyền, ON/OFF/AUTO, lịch sử |
| Widget | Chưa có | `FarmWidget.kt`: Explicit Intent, IMMUTABLE, chỉ mở app; manifest receiver không exported |
| APK/network/backup | HTTP demo, chưa R8 | Manifest, network_security_config, data_extraction_rules, build.gradle.kts, proguard-rules.pro; debug/release tách biệt |
| Token web | localStorage/sessionStorage | `shared.jsx`, `main.jsx`: token chỉ RAM, reload đăng nhập lại |
| Lệnh thiết bị | Timer backend tự cập nhật | `MqttDevices.java`: publish thật, xác minh event, ACK timeout, trạng thái offline |
| Chống phát lại thiết bị | Chưa có | `DeviceEnvelope.java`, `protocol.py`, `simulator.py`: HMAC, seq bền vững, expiry |
| Thẻ | PIN + đối chiếu hồ sơ | `EmployeeApplet` INS 11/60, `CardWorker` PROVE, `CardProof.java`, `Api.kioskLogin`: challenge ngẫu nhiên và khóa riêng từng thẻ |
| API abuse | Chưa có limiter | `SecurityFilter.java`: giới hạn tần suất/body, headers |
| Dependency | Spring Boot 3.5.0, Vite 7.0.0, Playwright 1.52.0 | Cập nhật Spring Boot 3.5.16, Vite 7.3.8, Playwright 1.65.2; cryptography 50.0.0 cho công cụ PKI; lưu kết quả audit frontend/Python |
| DB | Schema nền | `database/003-security.sql`: bảng khóa public/challenge/nonce/seq/heartbeat và khóa thẻ mã hóa; migration cộng thêm, không reset dữ liệu |

## Luồng trình bày ngắn

1. Chỉ ra yêu cầu bảo mật và rủi ro cụ thể.
2. Mở file trong bảng, giải thích dữ liệu vào/ra và nơi kiểm tra thực sự.
3. Demo lệnh hợp lệ và lệnh bị từ chối tương ứng; mở kết quả test.
4. Nêu giới hạn: không NFC RF, chưa kiểm thử ESP32, chưa hardware attestation, kiểm tra root/R8 không bảo vệ tuyệt đối.

```powershell
git diff --stat main...security-branch
git log --oneline main..security-branch
git diff main...security-branch -- android/app/src/main/java/vn/agricard/mobile/BiometricSigner.kt
git diff main...security-branch -- backend/src/main/java/vn/agricard/Api.java
```

Trong lúc thay đổi chưa commit, dùng `git diff main -- <đường-dẫn>`; cú pháp ba chấm chỉ phản ánh các commit trên nhánh. Không trộn kết quả kiểm thử lịch sử của main với phase bảo mật.
