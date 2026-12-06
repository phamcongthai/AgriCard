# Giao thức MQTT AgriCard v1 — bàn giao firmware

Đã có backend và simulator tham chiếu trên `security-branch`. Firmware thật do người giữ phần cứng triển khai; chưa nghiệm thu ESP32. Đọc cùng [HARDWARE-HANDOFF.md](HARDWARE-HANDOFF.md).

## Danh tính và topic

Mỗi thiết bị chấp hành có một `device` ID, một `area`, một khóa HMAC 32 byte riêng và một chứng chỉ TLS client. Demo có ID 1/2 thuộc area 1 (PUMP/LIGHT), 3/4 thuộc area 2, 5/6 thuộc area 3. Không suy ra chân GPIO từ các ID này. Nếu một ESP32 quản lý nhiều chấp hành, cần chốt mô hình một board/nhiều danh tính hoặc sửa ACL/giao thức có phiên bản trước khi tích hợp; không chia sẻ private key tùy tiện.

| Topic | Backend | Thiết bị có CN là `<id>` |
|---|---|---|
| `agricard/v1/devices/<id>/commands` | publish | subscribe chính ID đó |
| `agricard/v1/devices/<id>/events` | subscribe | publish chính ID đó |

Broker TLS 8883, tối thiểu TLS 1.2, xác minh CA/hostname và bắt buộc client certificate. CN backend=`backend`; CN thiết bị là chuỗi ID số. QoS 1, **retain=false** cho tất cả bản tin v1. QoS có thể giao trùng; bộ đếm bên dưới vẫn bắt buộc. Không dùng MQTT username/password chung cho app và thiết bị. Android không kết nối broker trực tiếp.

## Envelope chính xác

```json
{"payload":"<base64-standard-cua-UTF8-JSON>","mac":"<64-ky-tu-hex-thuong>"}
```

`mac = HMAC-SHA256(key=hex_decode(device_key), message=ASCII(payload))`. Phải xác minh MAC bằng so sánh thời gian hằng **trước khi** tin payload. Sau đó base64-decode và parse JSON. Không parse rồi serialize lại để kiểm MAC. Giới hạn envelope 16.000 byte. Vector liên ngôn ngữ có thể sinh bằng `protocol.encode`; Java dùng `DeviceEnvelope.mac` cùng đầu vào. Không đưa khóa thật vào báo cáo/vector công khai.

Lệnh sau khi giải mã payload:

```json
{"v":1,"id":"123","seq":42,"device":1,"area":1,"action":"IRRIGATE","duration":10,"threshold":30.0,"enabled":false,"expires":1796520000}
```

- `id`: ID action log dạng chuỗi; trả nguyên trong ACK.
- `seq`: số nguyên tăng theo từng device, lưu bền vững ở PostgreSQL. Firmware phải dùng kiểu nguyên đủ rộng (64 bit).
- `expires`: Unix UTC giây, backend hiện cấp hạn 15 giây. Thiết bị chỉ nhận khi `now < expires <= now+30`.
- `action`: ON, OFF, IRRIGATE, AUTO. LIGHT chỉ nhận ON/OFF.
- `duration`: 1–300 giây; `threshold`: số hữu hạn 0–100 (% độ ẩm đất); `enabled`: boolean thực.
- AUTO cập nhật cấu hình và đưa trạng thái tức thời về OFF; tự động tưới khi độ ẩm dưới ngưỡng, tối đa duration mỗi chu kỳ. Bản tham chiếu chưa có ngưỡng hysteresis thứ hai.
- ON bơm tham chiếu có giới hạn 300 giây; OFF tắt và vô hiệu auto; IRRIGATE chạy trong duration và vô hiệu auto. Các giá trị an toàn cần chủ phần cứng duyệt trước khi nối tải thật.

## Trình tự nhận lệnh bắt buộc

1. Từ chối retained command, bản tin quá lớn hoặc envelope lỗi.
2. Xác minh HMAC; kiểm `v`, device và area đúng danh tính được cấp.
3. Kiểm đồng hồ UTC đã sẵn sàng; từ chối lệnh hết hạn hoặc có hạn quá xa.
4. Kiểm `seq > last_seq`; kiểm action, kiểu dữ liệu, phạm vi tham số và khả năng thiết bị.
5. **Ghi last_seq bền vững trước khi tác động relay.** Reboot không làm reset bộ đếm. Nếu không ghi được thì không thực thi.
6. Thực hiện lệnh một lần, gửi event ACK có trạng thái thực tế. Bản tham chiếu từ chối lệnh trùng và không ACK lại; backend sẽ timeout nếu ACK đầu tiên bị mất. Backend v1 không tự retry lệnh điều khiển; người dùng xem trạng thái rồi xác thực/gửi lệnh mới nếu cần.

Nếu reset bộ nhớ firmware, phải thực hiện quy trình tái cấp phát danh tính/khóa và đồng bộ bộ đếm có kiểm soát. Không reset seq về 0 khi vẫn dùng khóa cũ. Sao lưu/khôi phục DB backend lùi seq cũng cần đồng bộ lại với thiết bị.

## Event/ACK/telemetry

Payload trước khi đóng envelope:

```json
{"v":1,"device":1,"area":1,"time":1796520000,"eventId":"550e8400-e29b-41d4-a716-446655440000","state":true,"auto":false,"threshold":30.0,"duration":10,"commandId":"123","accepted":true,"readings":{"TEMP":28.0,"HUMIDITY":71.0,"SOIL":44.5,"LIGHT":680.0}}
```

- Dùng cùng khóa device để HMAC envelope. `eventId` UUID mới cho mỗi event; thời gian lệch quá 30 giây bị backend từ chối.
- ACK có `commandId` và `accepted`; heartbeat định kỳ không có hai trường này. Không trả ACK thành công khi relay chưa thực hiện.
- `state`: trạng thái thực, `auto`: cấu hình thực; readings theo °C, %, %, lux. Simulator gửi mỗi 3 giây; PUMP đại diện readings của area.
- Backend chỉ đánh dấu log đang SENT thành SUCCESS khi ACK đúng device, đúng ID và trong cửa sổ 20 giây. Không có ACK thì FAILED, không tự suy ra thành công.
- Không có heartbeat 20 giây thì thiết bị được đánh dấu offline ở lượt quét kế tiếp (backend quét mỗi 10 giây). Mất mạng: simulator tắt relay; chính sách firmware thật phải được xác nhận và kiểm thử.

## Tài liệu/artefact bên phần mềm cung cấp

- `security/mosquitto.conf`, `security/mqtt-acl`: TLS và ACL.
- `security/device-simulator/protocol.py`: envelope và kiểm tra lệnh.
- `security/device-simulator/simulator.py`: hành vi tham chiếu và SQLite lưu seq/config.
- `backend/.../MqttDevices.java`: tạo lệnh, HMAC, xử lý ACK/telemetry.
- `security/test-mqtt.py`: thử trực tiếp TLS/ACL/phát lại/sửa MAC/reboot.
- Cấu hình thật nằm ở `data/security/devices/<id>` (ignored). Chỉ cấp đúng bộ chứng chỉ/private key/HMAC cho thiết bị đó qua kênh riêng. Không gửi toàn bộ thư mục backend hoặc CA private key cho firmware.

Khi thay simulator bằng ESP32: dừng service `device<id>` tương ứng để tránh hai bên cùng điều khiển một danh tính, cấu hình DNS/IP broker có SAN đúng, nạp chứng chỉ và khóa riêng, chạy bảng nghiệm thu trong hardware handoff. Demo broker hiện chỉ publish host loopback; mở cổng LAN cần chủ máy cấu hình có chủ đích, không tự tắt firewall.
