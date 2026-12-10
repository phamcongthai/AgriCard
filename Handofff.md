# Handoff kỹ thuật — AgriCard `security-branch`

Đọc [README](README.md) trước, rồi [CLOUD-DEPLOY.md](docs/CLOUD-DEPLOY.md). Branch này dùng NTAG215 vật lý; `main` dùng Oracle Java Card Simulator. Không trộn các quy trình triển khai.

## Điểm vào mã nguồn

- `frontend/`: duy nhất web admin React/Vite. `VITE_API_BASE_URL` là **origin** HTTPS của Render, không có `/api`; `vercel.json` hỗ trợ route SPA.
- `backend/`: API Spring Boot, PostgreSQL, AES-GCM NDEF, PIN BCrypt+pepper, quyền, sinh trắc học, MQTT. `Api.java` là luồng chính, `NfcPayload.java` codec, `NfcIssuerApi.java` cấp/kiểm thẻ, `MqttDevices.java` MQTT, `DeviceEnvelope.java` HMAC. `schema.sql` chạy lúc khởi động.
- `android/app/`: app nhân viên; `android/kiosk/`: kiosk và Activity cấp thẻ; `android/shared/`: HTTP client/tài nguyên chung. `NfcRecords.kt` ghi/đọc NDEF.
- `docker/cloud-backend.Dockerfile` + `render.yaml`: Render; `frontend/vercel.json`: Vercel.
- `database/001-schema.sql`: SQL bàn giao. **Không nhập `002-demo.sql` lên Supabase production** vì chứa tài khoản demo cũ.
- `scripts/Test-Nfc-Api.py`: smoke test API với DB dùng một lần; POST `/complete` mô phỏng lời xác nhận của Android, không chứng minh ghi RF.

## Biến môi trường Render

Bắt buộc: `AGRI_DB_URL` (JDBC PostgreSQL Supabase bật SSL), `AGRI_DB_USER`, `AGRI_DB_PASSWORD`, `AGRI_MASTER_KEY` (32 byte hex), `AGRI_NFC_KEY` (32 byte hex, khác master), `AGRI_PIN_PEPPER` (32 byte hex), `AGRI_ADMIN_PASSWORD`, `AGRI_WEB_ORIGIN` (origin Vercel chính xác). `PORT` do Render cấp. **Giữ bản sao an toàn của các khóa**: mất/đổi khóa khiến dữ liệu hoặc thẻ đã phát hành không giải mã được.

Để điều khiển: `AGRI_MQTT_URI=ssl://<host>:8883`, `AGRI_MQTT_USERNAME`, `AGRI_MQTT_PASSWORD`, `AGRI_DEVICE_CONFIG_JSON` dạng `{"1":{"key":"<64 hex>"}}`. `1` là ID thiết bị trong DB. Khóa HMAC riêng từng thiết bị, bàn giao an toàn cho ESP32. Khi chưa có MQTT, quản lý/cấp thẻ hoạt động, lệnh điều khiển trả 503. Không đưa MQTT credential vào APK.

## Luồng cần kiểm tra

Nhân viên `POST /api/employee/requests`; admin `POST /api/admin/requests/{rid}/issue`; Android issuer `GET /api/admin/nfc/pending` → `POST /{id}/begin` → ghi NDEF → đọc lại → `POST /{id}/complete`; `POST /api/admin/nfc/inspect` xem nội dung thẻ vừa chạm. Kiosk `POST /api/kiosk/login` với `record` + `pin`. NDEF bắt đầu `AGC1.`; bên trong là AES-256-GCM (IV 12 byte, tag 16 byte, AAD `AgriCard/NTAG215/v1`) chứa serial, user ID, họ tên, DOB, CCCD, token. Không có ảnh/PIN/khóa trên thẻ. Backend lưu hash token và bản ghi đã phát hành mã hóa để đối chiếu.

Kiểm tra sau deploy: `GET https://<render>/api/health`, admin login, app nhân viên nộp hồ sơ, issuer ghi/đọc lại NTAG215, kiosk chạm thẻ/PIN, sai PIN ba lần, khóa/thu hồi và ACK MQTT từ ESP32. Chưa có RF/ESP32 thì báo rõ chưa kiểm thử end-to-end vật lý. **NTAG215 không chống clone NDEF**.

## Đã kiểm tra trên máy dev

Maven unit tests, Vite build/Playwright và hai APK debug/release đã qua; Android emulator API 37 qua 5 bài instrumentation. API smoke test trên PostgreSQL 17 cô lập đã qua cấp, giải mã, PIN sai/đổi/khóa, thu hồi. **Dockerfile cloud hai giai đoạn đã build thành công** (máy dev cần `docker build --network host ...` vì DNS Docker mặc định chập chờn); container JRE 21 chạy cùng PostgreSQL cô lập và qua smoke test. Chi tiết ở [TESTING.md](docs/TESTING.md). Chưa có credential cloud, thẻ NTAG215 hay ESP32 để kiểm tra deployment/RF/thiết bị thật trong phiên này.
