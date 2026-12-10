# SQL trên `security-branch`

`001-schema.sql` đồng bộ với `backend/src/main/resources/schema.sql`. Spring Boot tự thực thi khi khởi động trên DB Supabase trống; nếu nhập tay, chỉ chạy **001** một lần, rồi bật backend. Các câu `CREATE/ALTER ... IF NOT EXISTS` hỗ trợ khởi động lại. Không chạy `002-demo.sql`, `003-security.sql`, `003-card-crypto.sql` hay `Seed-Demo.ps1` trên DB cloud: chúng thuộc demo Java Card cũ hoặc cấu hình local. Không xóa dữ liệu cũ khi đổi nhánh. Xem [hướng dẫn deploy](../docs/CLOUD-DEPLOY.md).

Cột `cccd_cipher`, `photo_cipher`, `nfc_payload_cipher` lưu ciphertext AES-GCM; `pin_hash` lưu BCrypt có pepper. Cột `cccd`, `photo`, `pin_cipher`, `aid`, `profile_ascii` cũ vẫn tồn tại để schema tương thích dữ liệu trước đây nhưng bản ghi NFC mới dùng giá trị masked/blank/placeholder ở các cột đó. Backend chỉ chấp nhận thẻ có `nfc_payload_cipher` và `status=ACTIVE`; phải cấp thẻ mới qua Android. Không đưa khóa/mật khẩu/ảnh thật vào Git.
