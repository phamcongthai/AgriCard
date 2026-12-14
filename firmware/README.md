# AgriCard · Nhà kính A

Một ESP32 dùng một kết nối HiveMQ để điều khiển bơm và đèn ở `area_id=1`. Sơ đồ chân và mức bật lấy từ sketch cũ của nhóm. Mục tiêu biên dịch là ESP32 Dev Module (ESP32-WROOM). Chưa thử trên bo thật.

| Chức năng | GPIO | Cấu hình |
|---|---|---|
| Relay bơm, ID 1 | 18 | HIGH bật, LOW tắt |
| Đèn, ID 2 | 19 | HIGH bật, LOW tắt |
| DHT11 | 4 | Nhiệt độ và độ ẩm không khí |
| Độ ẩm đất | 34 | Đọc analog |
| Ánh sáng | 32 | Đọc AO. GPIO33 từng khai báo cho DO nhưng code cũ cũng không đọc DO. |

**Nạp một lần với Arduino IDE.** Giữ nguyên thư mục [AgriCardA](AgriCardA), điền 7 giá trị trong `secrets.h` theo mục 5, mở [AgriCardA.ino](AgriCardA/AgriCardA.ino) rồi chọn **Upload**. IDE tự biên dịch các file `.h`. Khi để trống thông tin mạng, bo chỉ đọc cảm biến qua USB và giữ cả hai GPIO điều khiển ở LOW.

**Lần đầu thử khi bơm chưa nối vào relay.** Tháo tải và ngắt nguồn ngoài trước khi thay dây. Xác minh relay thực sự nhả ở LOW, kể cả lúc reset. Kiểm tra mức tín hiệu và mạch đèn ở mục 4. Nếu relay của bạn bật ở LOW, thay `PUMP_ACTIVE` bằng `0` trong [BoardConfig.h](AgriCardA/BoardConfig.h) rồi nạp lại khi vẫn tháo tải.

## 1. Đấu thử ba cảm biến khi đã ngắt nguồn

Đọc tên chân trên bo. D34 nghĩa là GPIO34, không phải vị trí chân thứ 34. Chỉ cấp 3,3 V cho module có ghi hỗ trợ mức này. Không nối tín hiệu 5 V hoặc 12 V tới GPIO. [Giới hạn GPIO của Espressif](https://docs.espressif.com/projects/esp-faq/en/latest/hardware-related/hardware-design.html)

```text
         ESP32 DevKit V1                        Cảm biến
   ┌────────────────────────┐
   │ 3V3 ──────────────────────┬── VCC   DHT11
   │                        │  ├── VCC   Capacitive Soil v2.0
   │                        │  └── VCC   MH Photoresistor
   │ D4  ◀──────────────────────── DATA  DHT11
   │ D34 ◀──────────────────────── AOUT  Capacitive Soil v2.0
   │ D32 ◀──────────────────────── AO    MH Photoresistor
   │ GND ───────────────────────── GND   của cả ba cảm biến
   │ D18     để trống       │
   │ D19     để trống       │
   └────────── USB ─────────┘
                │
          Máy tính 5 V
```

| Linh kiện | Kiểm tra trước khi cắm |
|---|---|
| DHT11 | Đấu theo chữ in trên module. Kiểm tra điện trở kéo DATA lên 3V3. Nếu cảm biến rời chưa có điện trở kéo lên, xem [hướng dẫn DHT của Adafruit](https://learn.adafruit.com/dht/connecting-to-a-dhtxx-sensor). |
| Capacitive Soil Moisture v2.0 | Nối AOUT hoặc SIG vào GPIO34. Giữ phần mạch điện và đầu cắm khô. [Hiệu chuẩn cảm biến đất](https://make.cs.umass.edu/uc/soil-moisture.html) |
| MH Photoresistor | Tìm đúng chân AO hoặc A0. Để DO trống. Bản chỉ có DO báo sáng hoặc tối theo ngưỡng, không hỗ trợ đọc analog bằng cấu hình này. Nếu thiếu AO, không đặt mốc hiệu chuẩn ánh sáng. |

GPIO32 và GPIO34 đều thuộc ADC1, dùng được khi Wi-Fi chạy. Khi ngõ analog bị bỏ trống, số ADC có thể dao động ngẫu nhiên. [Sơ đồ GPIO của Espressif](https://docs.espressif.com/projects/esp-idf/en/v5.5.2/esp32/api-reference/peripherals/gpio.html)

## 2. Nạp bản thử qua USB

Chỉ nạp khi bạn có thể thay chương trình hiện có trên bo. Cắm cáp USB có đường dữ liệu. Đóng cửa sổ khác đang dùng cổng COM.

### Cách nhanh trên máy đã chuẩn bị công cụ tại D:\AgriCard

Trong PowerShell, tìm cổng trước và sau khi cắm ESP32.

```powershell
Set-Location D:\AgriCard
.\firmware\AgriCard.ps1 -Action Ports
```

Thay `COM5` bằng cổng vừa xuất hiện. Lệnh Upload biên dịch rồi ghi chương trình vào bo. Lệnh Monitor mở cửa sổ đọc log ở 115200 baud.

```powershell
.\firmware\AgriCard.ps1 -Action Upload -Port COM5
.\firmware\AgriCard.ps1 -Action Monitor -Port COM5
```

Nhấn EN để xem log từ đầu. Nhấn Ctrl+C để đóng monitor trước khi nạp lại. Dùng `-Action Build` nếu chỉ muốn biên dịch. Công cụ trong `tools/agri-esp-build` dùng riêng cho máy này, không đi cùng bản Git.

### Cách dùng Arduino IDE trên máy khác

1. Mở File → Preferences. Thêm `https://espressif.github.io/arduino-esp32/package_esp32_index.json` vào Additional Boards Manager URLs. [Hướng dẫn Espressif](https://docs.espressif.com/projects/arduino-esp32/en/latest/installing.html)
2. Trong Boards Manager chọn **esp32 by Espressif Systems 3.3.13**. Firmware dùng ESP-IDF 5.x đi kèm phiên bản này.
3. Trong Library Manager cài **ArduinoJson 7.4.3**, **DHT sensor library by Adafruit 1.4.7** và **Adafruit Unified Sensor 1.1.15**. ESP-MQTT, TLS và mbedTLS đã đi kèm gói bo.
4. Mở [AgriCardA.ino](AgriCardA/AgriCardA.ino). Với bo ESP32-WROOM 4 MB, chọn Tools → Board → ESP32 Dev Module, để Partition Scheme mặc định. Chọn đúng Port. Giữ Erase All Flash Before Sketch Upload ở Disabled để giữ bộ đếm lệnh trong NVS.
5. Bấm Verify, sau đó Upload. Nếu dừng ở Connecting, giữ nút BOOT khi kết nối, nhả khi bắt đầu ghi. Mở Serial Monitor ở 115200 baud.

## 3. Đọc và hiệu chuẩn

Cứ 2,5 giây firmware in một dòng. Dưới đây là ví dụ minh họa, không dùng các số này làm mốc cho bo của bạn.

```text
DHT11=27.0 C, 68.0 % | SOIL_RAW=2614 (~36.2 %) | PHOTO_RAW=1520 (~4986 lux)
```

- Dấu `~` cho biết số ước tính theo công thức cũ của nhóm. Mặc định firmware gửi các ước tính này lên backend như số liệu thường. Muốn chỉ gửi giá trị đã hiệu chuẩn, đặt `USE_LEGACY_ESTIMATES = false`. `nan` nghĩa là không có số hợp lệ, firmware bỏ qua trường đó. Nếu DHT11 hiện `nan`, kiểm tra VCC, GND, DATA và điện trở kéo lên. Nếu giá trị analog kẹt 0 hoặc 4095, kiểm tra dây, điện áp, chân AO và vùng đo trước khi hiệu chuẩn.
- Đo `SOIL_RAW` trong đất khô và đất đã tưới đủ ẩm, cùng độ sâu. Ghi hai số ổn định vào `SOIL_DRY` và `SOIL_WET` trong [BoardConfig.h](AgriCardA/BoardConfig.h). Cần cách nhau ít nhất 100 đơn vị ADC. Phần trăm là tương đối theo hai mốc. Đất khô tương ứng 0%, đất ướt tương ứng 100%.
- Che rồi chiếu sáng quang trở để thấy `PHOTO_RAW` thay đổi. Có máy đo lux tham chiếu thì ghi hai cặp số vào `PHOTO_A`, `LUX_A`, `PHOTO_B`, `LUX_B`. Chỉ nội suy gần đúng trong khoảng giữa hai mốc. Quang trở phi tuyến nên kết quả không thay được máy đo lux. Nếu chưa có mốc, giữ nguyên `-1`. Không gửi giá trị ADC giả làm lux.
- Nạp lại sau mỗi lần sửa cấu hình. Bản để trống thông tin mạng chưa gửi số liệu lên Supabase.

## 4. Kiểm tra riêng mạch công suất

Code cũ cho biết mức lệnh HIGH/LOW. Kiểm tra riêng điện áp ngõ IN của relay, jumper H/L nếu có, dòng chạy và dòng khởi động của bơm cùng thông số LED trước khi nối tải.

| Ngõ ra dự kiến | Điều kiện để dùng |
|---|---|
| GPIO18 → IN của module relay | Chỉ nối thẳng đến IN nếu nhà sản xuất xác nhận IN tương thích logic 3,3 V, không kéo ngược lên điện áp cao. Nếu cần thì dùng tầng đệm hoặc cách ly tương thích. Không nối cuộn dây relay vào GPIO. Chọn trạng thái mặc định tắt khi ESP32 reset, kể cả khi chân thả nổi. |
| GPIO19 → LED báo nhỏ | Chỉ dùng LED dòng thấp phù hợp GPIO 3,3 V, kèm [điện trở hạn dòng nối tiếp](https://learn.adafruit.com/adafruit-arduino-lesson-2-leds/leds). Nếu dùng module có IN tương thích 3,3 V, GPIO19 điều khiển IN. |
| GPIO19 → đèn tải 5 V hoặc đèn công suất | Đèn dùng nguồn và mạch hạn dòng phù hợp. GPIO19 chỉ điều khiển [tầng MOSFET](https://learn.adafruit.com/adafruit-mosfet-driver) tương thích 3,3 V. Không lấy dòng nuôi đèn từ GPIO. |

Nếu dùng nguồn Samsung 12 V–4 A cho bơm 12 V, kiểm tra cực tính, tổng dòng khởi động của tải và định mức tiếp điểm **DC cho động cơ**. Không cấp 12 V vào ESP32, chân VIN, chân 5V, LED hay cảm biến. Khi thử, dùng USB riêng cho ESP32. Nếu muốn chạy toàn bộ từ adapter 12 V, cần bộ hạ áp 12 V xuống 5 V phù hợp. Không cấp đồng thời USB và nguồn ngoài vào bo. [Cấp nguồn bo ESP32](https://docs.espressif.com/projects/esp-dev-kits/en/latest/esp32/esp32-devkitc/user_guide.html) · [Lưu ý tải động cơ của Omron](https://omronfs.omron.com/en_US/ecb/products/pdf/precautions_pcb.pdf#page=7)

Ví dụ nhánh **tiếp điểm** dành riêng cho bơm DC 12 V đã kiểm tra định mức. Dùng COM và NO để bơm tắt khi relay nhả.

```text
+12 V DC ── cầu chì phù hợp ── COM   NO ─── cực dương bơm
  0 V DC ────────────────────────────────── cực âm bơm
```

Cần bảo vệ xung ngược phù hợp với loại động cơ và hướng dẫn của nhà sản xuất. Không dẫn dòng bơm qua breadboard hay ESP32. Chỉ xác định cách nối mass phía điều khiển khi biết module cách ly hay dùng mass chung. Thử trạng thái mặc định khi bật nguồn, reset, mất Wi-Fi và mất broker khi **bơm vẫn tháo rời**.

## 5. Kết nối Render và HiveMQ sau khi xác minh ngõ ra

1. Mở `AgriCardA/secrets.h` trên máy. Nếu vừa clone repo thì sao chép [secrets.example.h](AgriCardA/secrets.example.h) thành `secrets.h` cùng thư mục. Git bỏ qua `secrets.h`. Không chia sẻ file này hoặc bản .bin đã chứa khóa.
2. Điền Wi-Fi 2,4 GHz và `MQTT_HOST` chỉ gồm hostname HiveMQ. Firmware dùng TLS cổng 8883 và kiểm tra chứng chỉ. Tạo tài khoản cho bo trong [HiveMQ Cloud](https://docs.hivemq.com/hivemq-cloud/authn-authz.html). Nếu mật khẩu MQTT trước đây từng hiện khi chia sẻ màn hình và là mật khẩu thật, hãy thay nó ở HiveMQ và cập nhật bên dùng mật khẩu đó.
3. Điền `PUMP_KEY_HEX` lấy từ khóa `"1"` trong `AGRI_DEVICE_CONFIG_JSON` trên Render và `LAMP_KEY_HEX` từ khóa `"2"`. Mỗi giá trị đúng 64 ký tự hex. Không đưa khóa 3–6, mật khẩu cơ sở dữ liệu hay khóa NFC lên bo.
4. Trong [BoardConfig.h](AgriCardA/BoardConfig.h), từng ngõ ra có thể bật riêng. `-1` là khóa, `1` là GPIO mức HIGH thì bật, `0` là GPIO mức LOW thì bật. Chọn theo **toàn bộ mạch điều khiển**, kể cả tầng đảo tín hiệu nếu có. Nên thử đèn trước khi nối bơm.
5. Nạp chương trình. Kiểm tra log `MQTT ready (QoS 1).` sau khi Wi-Fi và đồng hồ NTP sẵn sàng. Chỉ ID đã bật mới gửi trạng thái định kỳ mỗi 5 giây. Cảm biến đi cùng bản tin của bơm hoặc của đèn khi chỉ đèn được bật. Nếu cả hai ngõ ra đều đặt `-1`, tháo dây điều khiển và chỉ đọc Serial.

**Khác biệt với firmware cũ.** Backend nhận ID số từ Supabase. ESP32 ký từng bản tin bằng khóa tương ứng với ID. Bỏ hẳn `MQTT_SECRET`, các topic `sensors/...` và `control/...` cũng như ID tự ghép từ MAC. Giữ xác minh chứng chỉ và bảo vệ sụt áp. Đèn nhận ON/OFF. Bơm nhận ON/OFF, IRRIGATE và AUTO khi đã cho phép. Sau khi mất kết nối hoặc khởi động lại, cần lệnh mới để kích hoạt lại bơm.

| ID | Bo nhận lệnh bằng Subscribe | Bo gửi trạng thái và ACK bằng Publish |
|---|---|---|
| 1 | `agricard/v1/devices/1/commands` | `agricard/v1/devices/1/events` |
| 2 | `agricard/v1/devices/2/commands` | `agricard/v1/devices/2/events` |

Dùng QoS 1 và không retain. Giới hạn tài khoản của bo vào các topic trên nếu gói dịch vụ cho phép. Firmware xác thực HMAC-SHA256, ID, khu vực, hạn lệnh và ghi số thứ tự từng thiết bị vào NVS trước khi tác động GPIO. Xem [giao thức MQTT](../docs/MQTT-PROTOCOL.md).

## 6. Nghiệm thu tại bàn

1. Trong Supabase kiểm tra `device_heartbeats.last_seen` cập nhật đúng ID. Các ID 3–6 có thể offline. Các giá trị cảm biến cũ trong DB không chứng minh firmware vừa gửi số mới.
2. Dùng tài khoản có quyền ở Nhà kính A. Bật đèn từ Android hoặc kiosk, kiểm tra thực tế rồi tắt. Xem Lịch sử chuyển từ `SENT` sang `SUCCESS` trong vòng 20 giây. Firmware đọc lại mức GPIO để gửi ACK, chưa có cảm biến dòng điện hay lưu lượng để chứng minh bơm đã chạy.
3. Thử relay khi chưa nối bơm. Yêu cầu tưới 2 giây. Kiểm tra relay nhả, không tự bật khi khởi động lại và tắt khi firmware phát hiện mất kết nối. Chỉ thử bơm có nước, có người giám sát sau khi đã kiểm tra tải và bảo vệ điện.
4. Bản demo giới hạn lệnh ON của bơm ở 10 giây. IRRIGATE dài hơn giới hạn sẽ bị từ chối. Lệnh bật mới khi bơm đang chạy không kéo dài lần tưới. Bộ hẹn giờ phần mềm riêng yêu cầu tắt GPIO khi hết hạn, không thay thế bảo vệ phần cứng.
5. `ALLOW_AUTO=false` theo mặc định. Chỉ đổi sau khi hiệu chuẩn và kiểm tra cảm biến. AUTO cho một lượt tưới khi độ ẩm thấp hơn ngưỡng, dừng khi đủ ẩm hoặc hết giờ. Muốn tự kích hoạt lượt tiếp theo, số đo phải tăng ít nhất 3 điểm phần trăm trên ngưỡng (tối đa 100%) rồi giảm lại. Mất số đo hợp lệ sẽ dừng AUTO. ADC thả nổi vẫn có thể trả số có vẻ hợp lệ, nên không dùng cho vận hành không giám sát.

### Kiểm thử phần mềm trên máy phát triển

[Kiểm thử C++](tests/test_firmware.cpp) dùng ArduinoJson 7, mbedTLS 3.6 và một lệnh ký sẵn bằng [Python](../security/device-simulator/protocol.py). Trên máy có trình biên dịch C++17, thư viện mbedcrypto và ArduinoJson, chạy từ gốc repo, thay thư mục include theo máy.

```sh
c++ -std=c++17 -I/path/to/ArduinoJson/src firmware/tests/test_firmware.cpp -lmbedcrypto -o build-test
./build-test
python -m unittest discover -s security/device-simulator -p test_protocol.py
```

Kiểm thử phần mềm không xác minh được dây nối, dòng tải, trạng thái relay lúc reset hay việc broker thực tế nhận bản tin.
