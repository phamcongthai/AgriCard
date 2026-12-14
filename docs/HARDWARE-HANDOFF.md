# Bàn giao ESP32 — `security-branch`

Xem [firmware và hướng dẫn thử Nhà kính A](../firmware/README.md). Theo sketch cũ của nhóm, ESP32 dùng GPIO18 cho relay bơm ID 1, GPIO19 cho đèn ID 2, cả hai bật bằng HIGH. DHT11 dùng GPIO4, độ ẩm đất dùng GPIO34 và ánh sáng dùng GPIO32. Khi để trống `secrets.h`, hai ngõ ra ở LOW và bo chỉ đọc cảm biến qua USB. Kiểm tra điện áp, dòng tải và trạng thái relay khi khởi động trước khi nối tải.

Phần mềm triển khai ở Vercel/Render/Supabase/HiveMQ Cloud. ESP32/cảm biến/relay do bạn cùng nhóm thực hiện; chưa thử phần cứng thật. Nhánh này dùng NTAG215 vật lý cho nhân viên, nhưng **ESP32 không đọc thẻ**: kiosk Android đọc NFC, backend xác thực/quyền rồi gửi lệnh MQTT.

Đọc [MQTT-PROTOCOL.md](MQTT-PROTOCOL.md) để viết firmware. Cần chốt với người giữ thiết bị: loại board, chân GPIO, relay active-high/low, board nào quản lý `device_id` nào, cảm biến và đơn vị, nguồn cấp, hành vi mất mạng/điện, giới hạn an toàn của bơm. Không nối tải bơm thật trước khi thử bằng LED/tải an toàn.

Mỗi `device_id` trong DB phải có khóa HMAC 32 byte riêng trong `AGRI_DEVICE_CONFIG_JSON` của Render và trong firmware tương ứng; **không commit khóa**. ESP32 kết nối HiveMQ Cloud qua TLS 8883, xác minh chứng chỉ/hostname. Tạo credential/ACL topic riêng cho thiết bị nếu gói HiveMQ cho phép; không dùng credential backend cho mọi ESP32. Android không giữ credential MQTT.

Thứ tự nghiệm thu: (1) ESP32 kết nối TLS, gửi telemetry/event HMAC; (2) backend hiện readings và online; (3) admin cấp quyền cho NV, kiosk NFC/PIN; (4) lệnh ON/OFF với tải an toàn, ACK đúng; (5) sai HMAC, replay `seq`, lệnh hết hạn, sai device/area đều từ chối **trước khi đổi relay**; (6) reboot không reset `last_seq`; (7) mất broker/đồng hồ/sensor chuyển về trạng thái an toàn đã thống nhất. Lưu commit firmware, pin map, config mẫu không bí mật và kết quả test để bàn giao.

Phần mềm hiện có `security/device-simulator/` để nghiên cứu giao thức, nhưng simulator local không phải thành phần deploy và không chứng minh ESP32 thật chạy. Người giữ phần cứng cần cung cấp kết quả test thực tế trước khi nhóm báo cáo “đã tích hợp phần cứng”.
