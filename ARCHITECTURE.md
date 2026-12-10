# Kiến trúc và giao thức

## Luồng hệ thống

```text
Android employee / employee web ─┐
Admin web ───────────────────────┼── Spring Boot :8180 ── PostgreSQL :55432
Kiosk web ───────────────────────┘          │
                                          ├── Thiết bị/cảm biến ảo
                                          └── CardGateway → Java worker → Oracle Simulator :9085
```

Chế độ Docker: Nginx/React → backend:8180 → db:5432; chỉ publish WEB_PORT (mặc định 8180). Client JAR Oracle và CAP được mount read-only bằng compose.card.yaml; Java worker Linux kết nối host.docker.internal:19085 tới simulator Windows, EEPROM riêng data/docker-card. Node/npm/Maven/JDK chỉ nằm trong build stages/image, không cần cài trên host cho phần web. App nhân viên hiện là Kotlin native, gọi trực tiếp REST; mã tại android/app/src/main/java/vn/agricard/mobile, không WebView.

Kiosk nhận token sau ba bước. Worker xác minh chữ ký RSA của thẻ bằng khóa công khai đã đăng ký khi cấp, applet kiểm tra PIN, rồi backend đối chiếu hồ sơ đọc từ thẻ với bản phát hành. Backend kiểm tra quyền theo khu vực ở mỗi lệnh điều khiển.

## Quan hệ DB

- `app_users`: username duy nhất, BCrypt, ADMIN/NV, trạng thái, một bộ quyền.
- `areas`: các khu vực trong một farm; không có bảng farm dư thừa.
- `permission_groups` → `permission_entries`: mỗi ô là area + VIEW/PUMP/LIGHT/AUTO.
- `card_requests`: hồ sơ, ảnh, PIN mã hóa, trạng thái duyệt, admin duyệt, ghi chú.
- `cards` lưu instance AID, mã thẻ, user, request, trạng thái, ảnh, hồ sơ ASCII và PIN mã hóa. Khi xác minh cấp thẻ thành công, backend ghi `crypto_version=2`, khóa công khai RSA và trạng thái `ACTIVE` trong cùng giao dịch.
- `devices`: bơm/đèn ảo thuộc area, online/state và cấu hình tự động.
- `sensors` → `sensor_readings`: số đo theo loại và thời điểm.
- `action_logs`: actor, area, thiết bị, thao tác, chi tiết, kết quả và thời gian hoàn tất.

Khi bơm ảo xác nhận lệnh tưới hẹn giờ hoặc bắt đầu một chu kỳ tự động, backend lưu thời điểm kết thúc vào `devices.irrigation_ends_at` trong cùng giao dịch với việc bật bơm. Lệnh `OFF` bị từ chối giữ nguyên hạn này. Mỗi 250 ms, backend kiểm tra các hạn đã đến, tắt bơm và ghi một sự kiện `IRRIGATION_END` hoặc `AUTO_END`, kể cả khi thiết bị đang được mô phỏng là offline. Backend cũng kiểm tra hạn ngay khi khởi động, nên chu kỳ hết hạn trong thời gian backend dừng sẽ được kết thúc khi backend chạy lại.

Khi nâng cấp từ bản chưa lưu hạn tưới, nhật ký chỉ đủ để khôi phục hạn của chu kỳ tự động. Backend kết thúc ngay chu kỳ `IRRIGATE` cũ còn chạy vì nhật ký cũ thiếu thời lượng. Lệnh bật thủ công `ON` vẫn có hiệu lực cho đến khi có lệnh thay thế.

Tối đa một yêu cầu đang mở và một thẻ ACTIVE/LOCKED/PIN_BLOCKED cho mỗi user. Cấp lại yêu cầu thu hồi thẻ trước. Hồ sơ được duyệt không bị biến thành “đã cấp” trước khi đọc lại xác minh thẻ.

## APDU Applet

Giao thức v2 dùng CLA `80`, package AID `F04147524903` và class AID `F0414752490301`. Mỗi thẻ có instance AID và cặp khóa RSA riêng.

| INS | Chức năng |
|---|---|
| 10 | Khởi tạo PIN một lần |
| 20 | Verify PIN; OwnerPIN giảm số lần thử khi sai |
| 21 | Đổi PIN: `[oldLength][oldPIN][newPIN]` |
| 30 | Ghi hồ sơ ASCII, offset qua P1/P2 |
| 31 | Ghi JPEG, offset qua P1/P2 |
| 32 | Khai báo dung lượng JPEG trước khi ghi |
| 40 / 41 | Đọc hồ sơ / ảnh đã giải mã theo đoạn tối đa 200 byte, offset là bội số của 200 |
| 42 / 43 | Đọc bản ghi AES-GCM của hồ sơ / ảnh sau khi xác minh PIN |
| 50 | Trả 8 byte gồm ready, tries, validated, infoLength(2), imageLength(2) và version=2 |
| 60 / 61 | Đọc modulus / exponent của khóa công khai RSA. Modulus được đọc thành hai phần 220 và 36 byte |
| 62 | Ký thử thách 32 byte bằng RSA-2048 với SHA-256, trả chữ ký 256 byte |

Hồ sơ tối đa 512 byte và JPEG tối đa 12.288 byte. Mỗi instance sinh khóa AES-256 riêng. Applet ghi từng đoạn trong một giao dịch, mỗi bản ghi gồm nonce 12 byte, ciphertext 200 byte và tag 16 byte. Khi đọc, applet kiểm tra tag trước khi trả dữ liệu rõ. Bảng lệnh và điều kiện đầy đủ nằm trong [handoff APDU v2](docs/CARD-CRYPTO-HANDOFF.md#5-apdu-protocol-v2).

PIN đi qua stdin của worker, không qua command line. Worker đọc lại ảnh/hồ sơ và đối chiếu toàn bộ sau cấp. Simulator `-i/-o` lưu EEPROM; mỗi worker disconnect/reset sau khi hoàn tất, không giữ OwnerPIN validated giữa các kết nối.

## API chính

- `/api/auth/login`, `/auth/logout`, `/me`, `/me/password`.
- `/api/employee/overview`, `/employee/requests`.
- `/api/admin/users`, `/groups`, `/requests`, `/requests/{id}/review`, `/requests/{id}/issue`, `/cards`, `/cards/{id}/status`, `/cards/{id}/read`, `/cards/{id}/crypto`, `/areas`, `/logs`.
- `/api/public/areas`, `/public/readings/{area}`: chỉ dữ liệu cảm biến công khai.
- `/api/kiosk/cards`, `/kiosk/login`, `/kiosk/areas`, `/kiosk/readings/{area}`, `/kiosk/logs/{area}`, `/kiosk/devices/{id}/command`, `/kiosk/pin`, `/kiosk/touch`.
- `/api/admin/devices/{id}/simulation`, `/admin/sensors/{id}/sample`: điều chỉnh mô phỏng.

Phiên kiosk: timeout server 135 giây từ hoạt động/touch hợp lệ; UI cảnh báo sau 120 giây. Polling GET không cập nhật hoạt động. Logout hủy token. Các quyền/khóa thẻ/trạng thái user được kiểm tra lại khi truy cập, không đóng băng quyền tại lúc login.

## Hướng phát triển phase bảo mật

Trên `main`, SCP03 bảo vệ bước quản trị LOAD/INSTALL. Khi vận hành, thẻ ký thử thách RSA mới trước khi worker gửi PIN. AES-GCM bảo vệ hồ sơ và ảnh lưu trong applet. Web/API dùng HTTP nội bộ và các APDU dữ liệu sau cấp truyền ở dạng rõ. Phạm vi bảo mật ứng dụng được bàn giao riêng trên `security-branch`.
