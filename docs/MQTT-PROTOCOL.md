# MQTT AgriCard v1 cho ESP32 và backend

Code chuẩn tham chiếu: `backend/src/main/java/vn/agricard/MqttDevices.java`, `DeviceEnvelope.java`, `security/device-simulator/protocol.py`. Giao thức v1 **chưa kiểm thử trên ESP32 thật**. HiveMQ Cloud dùng `ssl://host:8883`; backend dùng credential env, thiết bị nên dùng credential/ACL riêng. QoS 1, `retain=false` cho command/event. Android không kết nối broker.

| Topic | Backend | ESP32 của device `<id>` |
|---|---|---|
| `agricard/v1/devices/<id>/commands` | Publish | Subscribe đúng ID |
| `agricard/v1/devices/<id>/events` | Subscribe | Publish đúng ID |

Envelope JSON:

```json
{"payload":"<base64 standard của UTF-8 JSON>","mac":"<HMAC-SHA256 hex thường>"}
```

`mac = HMAC-SHA256(hex_decode(device_key), ASCII(payload))`. So MAC thời gian hằng **trước khi** parse payload; không parse JSON rồi serialize để tính lại MAC. Giới hạn envelope 16000 byte. Khóa 32 byte riêng từng `device_id` nằm trong Render `AGRI_DEVICE_CONFIG_JSON` và firmware, không trong repo.

Command sau khi giải mã `payload`:

```json
{"v":1,"id":"123","seq":42,"device":1,"area":1,"action":"ON","duration":10,"threshold":30.0,"enabled":false,"expires":1796520000}
```

ESP32 phải kiểm tra `v=1`, đúng device/area, action và phạm vi tham số, `now < expires <= now+30`, `seq > last_seq`. **Ghi `last_seq` bền vững trước khi tác động relay.** Reboot không reset seq. Lệnh hết hạn, không có đồng hồ tin cậy, sai HMAC/area/ID, retained hoặc duplicate phải từ chối; không tự thi hành lại. `id` là action-log ID dạng chuỗi, phải gửi lại trong ACK. Backend đặt hạn 15 giây và chờ ACK tối đa 20 giây. `ON`, `OFF`, `IRRIGATE`, `AUTO` là các action hiện có; LIGHT chỉ nhận ON/OFF. Giới hạn bơm/thời lượng an toàn phải được chủ phần cứng xác nhận và thực thi tại ESP32.

Event/ACK sau khi đóng envelope cùng HMAC:

```json
{"v":1,"device":1,"area":1,"time":1796520000,"eventId":"550e8400-e29b-41d4-a716-446655440000","state":true,"auto":false,"threshold":30.0,"duration":10,"commandId":"123","accepted":true,"readings":{"TEMP":28.0,"HUMIDITY":71.0,"SOIL":44.5,"LIGHT":680.0}}
```

`eventId` UUID mới cho mỗi event; lệch giờ >30 giây hoặc eventId trùng bị từ chối. Heartbeat/telemetry bỏ `commandId`/`accepted`. ACK chỉ `accepted=true` sau khi relay thực sự đổi. Backend đánh dấu `SUCCESS` khi ACK đúng device + command ID trong 20 giây; không có ACK là `FAILED`. ESP32 phải quản lý idempotency khi QoS 1 giao trùng. Kiểm tra replay sau reboot, mất mạng, chứng chỉ broker sai và ACL topic trước demo.
