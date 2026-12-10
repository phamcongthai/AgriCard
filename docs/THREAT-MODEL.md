> ARCHIVED LOCAL/ORACLE FLOW: This document predates the NTAG215 cloud deployment. Follow README.md, Handofff.md and docs/CLOUD-DEPLOY.md for current security-branch steps.

# STRIDE — phạm vi phase bảo mật AgriCard

Tài sản: tài khoản/phiên, PIN và khóa thẻ, khóa Keystore, quyền area, lệnh thiết bị, telemetry, CCCD/ảnh, nhật ký. Ranh giới tin cậy: Android/web → HTTPS gateway → backend/DB → MQTT broker → firmware; backend → bridge → Oracle Simulator. Điện thoại, mạng, APK và payload đầu vào đều không được coi là đáng tin chỉ vì có giao diện hợp lệ.

| STRIDE | Kịch bản | Biện pháp trong phase này | Minh chứng cần xem |
|---|---|---|---|
| Spoofing | Giả user, dùng token đơn lẻ bật bơm, giả thẻ/thiết bị | Password hash, kiểm trạng thái/quyền, chữ ký challenge bổ sung, thẻ challenge-response, mTLS thiết bị | security-integration, SecurityNativeTest, security-mqtt |
| Tampering | Sửa cấu hình lưu trữ, đổi action sau ký, sửa MQTT | AES-GCM, ràng buộc toàn bộ tham số trong challenge, HMAC envelope, TLS | SecurityNativeTest, SecurityTest, test_protocol, security-mqtt |
| Repudiation | Chối bỏ thao tác thiết bị | Audit user/area/device/lệnh và phân biệt SENT/SUCCESS/FAILED | UI/API logs; chưa có log append-only/chữ ký chống admin DB sửa |
| Information disclosure | Nghe lén, trích token/khóa từ APK/backup/log | HTTPS/MQTTS, Keystore, token RAM, secret ngoài Git, backup rules/FLAG_SECURE, R8 và log policy | TLS tests, manifest/release APK, Keystore tests; chưa đảm bảo trước OS bị chiếm hoàn toàn |
| Denial of service | Flood login/lệnh, offline broker/thiết bị | Rate limit cơ bản, body limit, timeout ACK, heartbeat/offline, giới hạn chạy bơm giả lập | Rate-limit test và offline test; chưa là giải pháp DDoS mạng |
| Elevation of privilege | NV gọi API admin/area khác, bỏ qua vân tay UI | Backend kiểm quyền mỗi thao tác, proof mật mã một lần, thiết bị có ACL riêng | API forbidden tests, invalid signature/consumed challenge tests |

## Ánh xạ OWASP

Mobile Top 10 dùng để phân loại rủi ro. MASVS/MASTG dùng để chọn kiểm soát và cách kiểm thử: STORAGE (token/cấu hình/backup/log), CRYPTO (AES-GCM/Keystore/quản lý khóa), AUTH (biometric binding/quyền phía server), NETWORK (TLS/chứng chỉ), PLATFORM (exported/PendingIntent), RESILIENCE (R8/debug/root), PRIVACY (CCCD/ảnh và hiển thị). Đây là ánh xạ phạm vi, không phải chứng nhận đáp ứng toàn bộ OWASP.

## Các giới hạn phải nói rõ khi bảo vệ

- Chưa có hardware key attestation/Play Integrity; server kiểm tra khóa đã đăng ký, không chứng thực phần cứng Android. Enrollment hiện dựa trên mật khẩu và chứng minh giữ private key.
- Keystore trên emulator không tương đương TEE/StrongBox thật; bản release cần kiểm thử thêm trên điện thoại có biometric mạnh.
- PIN được giữ mã hóa trong backend theo nghiệp vụ đã chốt; quản trị hạ tầng giữ khóa master vẫn có khả năng giải mã. Không gọi đây là PIN chỉ tồn tại trên thẻ.
- Oracle Simulator, socket bridge và SCP03 demo keys chỉ nằm trong môi trường học tập cục bộ; chưa gia cố thành hệ thống phát hành thẻ thực.
- Log DB chưa chống sửa bởi DBA; hệ thống khóa/CA demo dùng tệp riêng, chưa có HSM, rotation tự động hoặc quy trình vận hành sản xuất.
- Trạng thái/bộ đếm device phải giữ qua reboot và phối hợp khi restore DB; không tự xóa volume để sửa lỗi.
- Firmware thật, khả năng bảo vệ khóa ESP32 và an toàn điện/nước do người phụ trách phần cứng triển khai và nghiệm thu theo handoff.
