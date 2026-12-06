# Bàn giao tích hợp phần cứng — security-branch

## Phạm vi và trạng thái

Người phụ trách phần cứng là thành viên trong nhóm đang giữ thiết bị, không phải người phát triển phần mềm trên máy này. Nhánh bảo mật có broker TLS, backend MQTT và simulator thiết bị riêng; firmware thật chưa tích hợp/nghiệm thu. **Đặc tả v1 cụ thể nằm tại [MQTT-PROTOCOL.md](MQTT-PROTOCOL.md)**; dùng đặc tả đó khi viết firmware, không dùng cách mô phỏng timer của main.

Giữ thẻ Java Card ảo trong Oracle Simulator. Tích hợp thiết bị thật không đồng nghĩa với chuyển sang thẻ NFC vật lý.

## Phân công

| Bên phần mềm | Bên phần cứng |
|---|---|
| Android, web admin/kiosk, backend và PostgreSQL | Firmware, cảm biến, relay và thiết bị chấp hành |
| Xác thực, quyền area, xác thực bổ sung cho thao tác quan trọng | Ánh xạ device/area sang chân và thiết bị thực tế |
| Cấu hình broker, TLS và quyền truy cập topic phía máy chủ | Kiểm tra chứng chỉ broker, giữ bí mật riêng của thiết bị |
| Tạo lệnh, theo dõi phản hồi và lưu audit | Xác minh lệnh, chống phát lại tại thiết bị, gửi ACK/trạng thái |
| Thiết bị giả lập dùng cùng giao thức để phát triển và kiểm thử | Kiểm thử tích hợp và an toàn trên phần cứng thật |

## Thông tin người giữ phần cứng cần cung cấp

- Loại board, số board, phiên bản SDK/framework và thư viện MQTT đang dùng.
- Repo/đường dẫn firmware hiện tại; hướng dẫn build và flash.
- Mỗi board quản lý area nào; danh sách cảm biến/thiết bị, đơn vị đo và sơ đồ chân.
- Topic và payload MQTT hiện có; cấu hình broker hiện tại đã loại bỏ mật khẩu.
- Relay kích mức cao/thấp; hành vi khi khởi động, mất điện, mất mạng và lỗi cảm biến.

Không đưa mật khẩu, khóa riêng hoặc thông tin Wi-Fi thật vào Git.

## Đặc tả phần mềm phải bàn giao trước khi viết firmware tích hợp

Các mục dưới đây được mô tả trong đặc tả v1. Người giữ phần cứng cần đối chiếu khả năng board và chốt mọi khác biệt trước khi tích hợp; không tự thay giao thức giữa hai bên.

1. Phiên bản giao thức; bảng topic telemetry, command, ACK và trạng thái kết nối; QoS và chính sách retained cho từng loại.
2. JSON Schema và bản tin mẫu: định danh device/area, mã lệnh, thao tác, tham số, đơn vị đo, thời điểm phát hành, hết hạn, kết quả và mã lỗi.
3. Cơ chế xác thực lệnh: thuật toán, định dạng byte được ký/xác thực, cách mã hóa, vector kiểm thử hợp lệ/không hợp lệ. Không tự triển khai hai cách tuần tự hóa JSON khác nhau ở hai phía.
4. Chống phát lại: định danh lệnh/bộ đếm, lưu trạng thái đã xử lý, xử lý sau reboot và khi đồng hồ chưa đồng bộ. Timestamp đơn lẻ không đủ.
5. Cấp phát/thu hồi danh tính thiết bị, CA/chứng chỉ, tài khoản MQTT riêng và ACL theo device. Không dùng chung tài khoản quản trị broker cho tất cả thiết bị.
6. Timeout, retry, tính idempotent, ACK, trạng thái thực tế và cách khôi phục sau mất kết nối. Lệnh gửi đi chưa đồng nghĩa với thiết bị thực hiện thành công.
7. Quyền ưu tiên manual/auto; ngưỡng bật/tắt, dữ liệu cảm biến lỗi và giới hạn thời gian chạy bơm. Giá trị an toàn phải được bên phần cứng xác nhận.

## Quy trình tích hợp

1. Người giữ phần cứng cung cấp inventory và firmware hiện tại.
2. Hai bên chốt đặc tả có phiên bản và vector kiểm thử; phần mềm cung cấp broker thử nghiệm và cấu hình mẫu không chứa bí mật.
3. Kiểm tra kết nối TLS, đăng nhập và nhận telemetry trước; thử lệnh bằng LED/tải an toàn trước khi nối bơm thật.
4. Kiểm tra command → ACK → trạng thái thực tế → giao diện → audit, bao gồm sai quyền và lỗi mạng.
5. Chạy các ca nghiệm thu dưới đây; ghi phiên bản firmware, cấu hình phần mềm và kết quả. Người phụ trách phần cứng xác nhận phần thử nghiệm thực tế.

## Nghiệm thu phần cứng bắt buộc

- Lệnh hợp lệ điều khiển đúng thiết bị/area, có phản hồi và trạng thái thực tế.
- Lệnh sai xác thực, bị sửa, sai device/area hoặc hết hạn không làm relay hoạt động.
- Gửi lại lệnh đã xử lý không kích hoạt thêm; kiểm tra cả sau reboot.
- Retry khi mất ACK không gây thực hiện lặp ngoài ý muốn.
- Chứng chỉ broker không hợp lệ và truy cập topic ngoài quyền bị từ chối.
- Mất mạng, reboot, lỗi cảm biến và đồng hồ chưa sẵn sàng được xử lý theo chính sách đã chốt.
- Không chạy lại lệnh điều khiển cũ khi thiết bị kết nối lại.
- Không lộ khóa/mật khẩu trong repo, log hoặc bản tin lỗi.

## Bằng chứng bàn giao

Ghi mã commit firmware/phần mềm, phiên bản board/SDK, hướng dẫn build/flash, bảng ánh xạ dây, cấu hình mẫu, kết quả từng ca thử và hạn chế còn lại. Bí mật triển khai chuyển qua kênh riêng; Git chỉ chứa mẫu và hướng dẫn cấp phát.

Kết quả simulator chỉ chứng minh phần đã kiểm thử trên simulator. Chỉ ghi “đã kiểm thử phần cứng” sau khi người giữ thiết bị chạy và cung cấp bằng chứng; hiện trạng là **chưa tích hợp phần cứng thật**.
