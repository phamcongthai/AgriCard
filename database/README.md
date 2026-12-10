# SQL bàn giao PostgreSQL

**Nhánh bảo mật:** Docker security nhập lần lượt 001 → 002 → [003-security.sql](003-security.sql). Tệp 003 chỉ bổ sung bảng/cột, không xóa hoặc reset dữ liệu. Backend cũng áp dụng các khai báo idempotent tương ứng khi khởi động. Không nhập lại 002 vào DB đã có dữ liệu. Xem [SECURITY.md](../docs/SECURITY.md) để dùng DB/khóa/EEPROM riêng với main.

1. `001-schema.sql`: cấu trúc, index và quan hệ; giữ đồng bộ với schema backend.
2. `002-demo.sql`: dữ liệu hư cấu dùng để dựng demo mới (1 admin, 8 NV, 3 area, 3 bộ quyền, thiết bị/cảm biến). Từ chối nhập nếu đã có user. BCrypt là mật khẩu demo công khai; không phải bản dump database cá nhân.
3. Khởi động backend/simulator rồi chạy `scripts/Seed-Demo.ps1`: nạp hồ sơ/PIN/ảnh từ `demo/employees.json`, tạo applet instance thật và so sánh ảnh đọc lại. Khóa mã hóa PIN của backend do Setup tạo riêng mỗi máy; khóa AES bảo vệ dữ liệu trên thẻ và cặp RSA do từng applet tự sinh khi cài, không cần chia sẻ khóa máy dev.

Khuyên chạy `Setup.cmd` ở root để thực hiện đủ thứ tự. Cách nhập riêng nếu đã tự tạo database rỗng và cấu hình PGPASSWORD:

```powershell
& .\tools\pgsql\bin\psql.exe -X -h 127.0.0.1 -p 55432 -U agricard -d agricard -v ON_ERROR_STOP=1 -f .\database\001-schema.sql
& .\tools\pgsql\bin\psql.exe -X -h 127.0.0.1 -p 55432 -U agricard -d agricard -v ON_ERROR_STOP=1 -f .\database\002-demo.sql
```

Làm trước khi backend tự seed DB trống. SQL dùng UTF-8. Ảnh PNG/JPEG đã commit trong `demo/portraits`; PIN demo 123456 được BE mã hóa khi Seed-Demo gọi API. SQL không chứa EEPROM: SQL thành công chưa đồng nghĩa đã có thẻ, phải chạy Seed-Demo và xác minh APDU. Schema migration v2 được backend áp dụng lúc khởi động.

Để mang nguyên dữ liệu hiện hữu dùng Prepare-Transfer riêng, không đưa config/EEPROM/backup có khóa của người dùng lên GitHub. Xem Handofff.md ở root.

## Nâng cấp main AES/RSA — 08/12/2026

`003-card-crypto.sql` bổ sung `cards.crypto_version` và `cards.rsa_public_key` trên DB cũ, không xóa user/quyền/log. Schema mới `001-schema.sql` cũng đã bao gồm hai cột này; backend tự áp dụng câu ALTER idempotent lúc khởi động. Version mặc định 1 chỉ dành cho nhận diện thẻ cũ; cấp thẻ mới thành công mới ghi version2 và public key. Không lưu AES key/private RSA key trong DB.

Nếu cần bỏ thẻ cũ để cấp lại, dùng `scripts/Reset-Legacy-Cards.ps1 -ConfirmReset` theo [handoff](../docs/CARD-CRYPTO-HANDOFF.md), có backup trước khi xóa. SQL schema/demo không mang theo khóa hay EEPROM của máy phát triển. Máy bạn clone mới sẽ tự sinh khóa khi cấp lại 8 thẻ demo.
