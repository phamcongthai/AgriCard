# Bàn giao AES/RSA — môn Thẻ thông minh, nhánh main

## 1. Mục tiêu và phạm vi

Yêu cầu lần 2 ngày 14/12/2026: lưu thông tin mã hóa AES trên thẻ; xác thực thẻ bằng RSA. Triển khai trên `main`, độc lập với môn Bảo mật ở `security-branch`. Admin/kiosk React, backend Spring Boot, PostgreSQL, app nhân viên Kotlin native, thẻ là Oracle Java Card Simulator 26.0 / Java Card 3.2. Thiết bị farm vẫn giả lập trong backend main. Không có NFC radio hay ESP32 trong phạm vi này.

## 2. AI/người tiếp quản cần đọc gì?

| Tệp | Nội dung cần tìm |
|---|---|
| `card/src/vn/agricard/card/EmployeeApplet.java` | constructor tạo AES/RSA; `write` mã hóa; `read` xác minh tag và giải mã; `process` xử lý APDU |
| `card/applet.conf` | package/class AID mới, target 3.2 |
| `bridge/CardWorker.java` | SCP03 LOAD/INSTALL; đọc khóa công khai; RSA challenge-response trước PIN; chia đoạn APDU |
| `backend/.../CardGateway.java` | gọi worker qua stdin, khóa truy cập tuần tự, chuyển lỗi ra HTTP |
| `backend/.../CardRsa.java` | challenge mới 32 byte, xác minh RSA ở backend cho màn hình bằng chứng |
| `backend/.../Api.java` | cấp thẻ, lưu public key, read, crypto diagnostic, kiosk, đổi PIN |
| `frontend/src/Admin.jsx` | nút kiểm chứng, bản ghi thật, ánh xạ byte từng trường |
| `database/003-card-crypto.sql` | SQL nâng cấp có thể chạy lặp lại |
| `tests/card_crypto_apdu.py`, `bridge/CardCryptoProbe.java` | kiểm thử Oracle thật trên 2 Simulator tạm |
| `frontend/tests/card-crypto.mjs` | API, sai khóa công khai, PIN3, kiểm tra UI và ảnh chụp |

Không dùng jCardSim để tuyên bố thay cho kiểm thử Oracle. Không thêm bypass khi RSA/Simulator lỗi. Không thêm APDU xuất khóa. Không ghi PIN vào log/command line. Khi sửa CAP, applet đã LOAD trong EEPROM không tự cập nhật theo file CAP trên đĩa: cần cấp lại trên EEPROM mới hoặc quản lý vòng đời package đúng cách.

## 3. Dữ liệu và khóa

- Một applet instance tương ứng một thẻ nhân viên trong mô hình này. Nhiều instance chạy chung một Simulator; đây không phải nhiều chip vật lý riêng biệt.
- Package AID `F04147524903`, class AID `F0414752490301`. Instance AID được tạo riêng khi cấp, lưu tại `cards.aid`. Package cũ main là `...01`; security là `...02`.
- Mỗi instance tự sinh AES **256 bit** và RSA **2048 bit** trong constructor. Private key RSA và AESKey là đối tượng khóa persistent, không cung cấp lệnh xuất. Public key lưu DB dạng Base64 của X.509 SubjectPublicKeyInfo, không phải chứng thư CA.
- `cards.crypto_version=2`, `cards.rsa_public_key` chỉ được cập nhật cùng ACTIVE sau khi ghi/đọc đối chiếu thành công. Schema cũ nâng cấp có default version=1 để tránh coi thẻ cũ là thẻ mới. Backend từ chối v1/null key, không tự đọc public key của thẻ lúc login rồi tin nó.
- Hồ sơ ASCII: `serial|userId|fullNameWithoutAccents|dob|cccd`. Họ tên Việt được chuẩn hóa ở backend. Thẻ không dùng String UTF-8 tùy ý.
- `info`: tối đa 512 byte plaintext, vùng persistent 3 × 228 = 684 byte. `image`: JPEG tối đa 12.288 byte; cấp phát theo dung lượng JPEG thực tế, tối đa 62 × 228 = 14.136 byte. Không giữ sẵn 14 KB cho mỗi nhân viên khi ảnh chỉ 6–7 KB. Chỉ các đoạn đã ghi theo `infoLen/imageLen` được đọc. Thẻ mô phỏng vẫn có giới hạn tổng bộ nhớ, không được hứa số nhân viên vô hạn.
- Mỗi đoạn: 200 byte plaintext (phần cuối đệm 0), AES-GCM ciphertext 200 byte, nonce CSPRNG 12 byte mới mỗi lần ghi, tag 16 byte. AAD 5 byte: loại 0x30/0x31 + offset 2 byte big-endian + độ dài thật 2 byte. Tag gắn dữ liệu với đúng loại/vị trí/độ dài.
- GCM không cần PKCS padding. Đệm 0 phục vụ kích thước record cố định, độ dài gốc được giữ riêng. Dữ liệu giải mã chỉ được trả sau khi tag hợp lệ. Mỗi record commit transaction; toàn bộ ảnh nhiều record không phải một transaction duy nhất. Ghi/cấp lỗi không chuyển ACTIVE; retry dùng instance AID mới.
- Scratch buffers dùng RAM transient và bộ xử lý GCM/RSA/random được chia sẻ trong cùng package context để không hết tài nguyên khi cài nhiều nhân viên. Mỗi thao tác init lại đúng khóa của instance. Khóa, PIN, ciphertext, độ dài vẫn riêng từng instance. Chỉ basic channel, request nối tiếp qua synchronized gateway; chưa hỗ trợ APDU xen kẽ đa logical channel.
- Applet dùng OwnerPIN(3,8). PostgreSQL giữ PIN đã xác nhận dưới dạng mã hóa bằng Vault. Khi đổi PIN, backend lưu riêng PIN mới đã mã hóa vào `cards.pending_pin_cipher` trước khi gửi lệnh tới thẻ. Khi thẻ xác nhận, backend cập nhật PIN của thẻ và hồ sơ cấp thẻ, đồng thời xóa giá trị chờ trong cùng giao dịch.
- Nếu backend dừng giữa hai bước, lần đăng nhập kiosk thành công sẽ đồng bộ PIN mà thẻ vừa xác nhận sau khi kiểm tra RSA và đối chiếu hồ sơ. Admin cũng có thể đọc thẻ trước: khi bộ đếm còn đủ ba lượt, worker kiểm tra PIN đang chờ. Nếu PIN đó chưa có hiệu lực hoặc bộ đếm đã giảm, giao diện yêu cầu chủ thẻ đăng nhập kiosk với PIN hiện tại. Backend ghi sự kiện `PIN_SYNC` khi đồng bộ thành công.

## 4. Luồng nghiệp vụ

**Cấp:** NV đăng nhập, gửi hồ sơ/ảnh/PIN → admin duyệt và chọn bộ quyền → backend tạo serial/AID → worker dùng SCP03 cài applet → constructor sinh khóa → khởi tạo/VERIFY PIN → ghi từng đoạn (applet AES mã hóa) → đọc giải mã toàn bộ, so byte → đọc public key và tự kiểm tra thử thách RSA → DB ghi public key/version và ACTIVE.

Đăng ký public key ban đầu dựa trên phiên cấp thẻ được tin cậy và SCP03; không có PKI/chứng chỉ nhà sản xuất. Khóa GP demo công khai trong cấu hình chỉ dùng môi trường học tập.

**Kiosk:** DB kiểm tra thẻ/user ACTIVE → SELECT đúng instance → kiểm tra protocol v2 → worker tạo challenge mới 32 byte bằng SecureRandom → applet SHA256withRSA ký bằng private key → worker xác minh bằng public key đã đăng ký từ DB → VERIFY PIN → applet kiểm tra tag/giải mã hồ sơ → backend đối chiếu hồ sơ với DB → tạo phiên → tra quyền area. Lệnh điều khiển vẫn kiểm tra quyền ở backend.

**Đọc:** admin → Đọc thẻ → cùng bước RSA rồi PIN → đọc/giải mã đầy đủ info và JPEG qua APDU. Danh sách ảnh trong DB không phải bằng chứng đọc thẻ.

**Kiểm chứng:** admin → Kiểm tra AES / RSA → backend tự tạo challenge mới và xác minh chữ ký → INSPECT lại qua RSA + PIN → trả plaintext đọc đầy đủ, record mã hóa đầu tiên của mỗi mảng, challenge/signature/public key. Có hai lần thử thách trong luồng diagnostic: challenge backend để trình bày; challenge nội bộ worker để bảo vệ thao tác INSPECT. Chỉ public transcript được hiển thị, không có khóa bí mật/PIN.

Không có endpoint nhận chữ ký cũ từ client để cấp phiên. Mỗi yêu cầu đồng bộ giữ challenge riêng; phản hồi của challenge A không xác minh được challenge B. RSA không thay thế PIN hay phân quyền.

## 5. APDU protocol v2

CLA `80`. P1/P2 = offset big-endian cho lệnh dữ liệu. Các lệnh không có offset phải P1=P2=00. Le đọc dùng 00 (256 byte).

| INS | Chức năng | Điều kiện |
|---|---|---|
| 10 | Khởi tạo PIN | Chỉ một lần |
| 20 | VERIFY PIN | Sai lần 1/2/3 → 63C2/63C1/63C0; đã khóa → 6983 |
| 21 | Đổi PIN: oldLen + old + new | Kiểm tra PIN cũ, giữ cơ chế 3 lần |
| 30 / 31 | Ghi plaintext hồ sơ / JPEG để applet mã hóa | PIN; đoạn ≤200, offset bội 200, ghi từ 0 rồi nối tiếp |
| 32 | Chuẩn bị ghi ảnh, data = tổng độ dài JPEG 2 byte big-endian | PIN; 1…12288 byte; cấp phát theo dung lượng thật, đặt imageLen=0 trước khi ghi |
| 40 / 41 | Đọc plaintext đã giải mã | PIN; offset bội 200, kiểm tra GCM tag trước khi trả |
| 42 / 43 | Đọc record mã hóa đầu/tiếp theo | PIN; phục vụ demo, chỉ đọc, không xuất khóa |
| 50 | STATUS 8 byte | ready, tries, validated, infoLen(2), imageLen(2), version=2 |
| 60 | Public modulus 256 byte | Đọc offset 0 (220 byte), 220 (36 byte) |
| 61 | Public exponent | Công khai |
| 62 | Ký challenge đúng 32 byte, trả chữ ký 256 byte | PIN đã được khởi tạo; được gọi trước VERIFY PIN |

Applet trả `6E00` khi CLA sai, `6D00` khi INS chưa được hỗ trợ và `6982` khi thiếu xác minh PIN hoặc tag sai. Bộ test kiểm tra ba lỗi GCM bằng cách ghi ba hồ sơ tổng hợp qua APDU thông thường trên CAP thử nghiệm.

## 6. Máy bạn: clone mới và triển khai

Yêu cầu Windows x64, Docker Desktop Linux containers; Oracle Tools + Simulator 26.0 (đã chấp nhận giấy phép), JDK phù hợp theo cấu trúc Handofff.md. Không đưa bộ Oracle vào Git.

```powershell
git clone --branch main https://github.com/phamcongthai/AgriCard.git D:\AgriCard
cd D:\AgriCard
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\Docker-Setup.ps1 -Port 8180
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\Docker-Card.ps1 -SmartCardHome D:\SmartCard
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\Seed-Demo.ps1 -BaseUrl http://localhost:8180
```

Clone mới tự tạo DB + schema mới và 8 nhân viên/ảnh demo; simulator tự sinh khóa khi cấp. Mở `http://localhost:8180/admin`. Không chạy Reset-Legacy trên clone mới vì không có thẻ cũ. Docker-Setup cài DB/BE/FE; Docker-Card build/verify CAP, khởi động jcsw 19085, gắn client JAR/CAP vào backend. CardWorker được biên dịch trong container. Chờ lệnh xác nhận backend/frontend healthy trước khi Seed.

Cấu hình SCP03 phải khớp với Simulator quản lý EEPROM. Khi cài mới, cả hai chế độ ưu tiên `<SmartCardHome>/config/oracle-client.properties`, sau đó dùng `samples/client.config.properties` đi kèm Simulator 26.0. Windows Setup sao chép mẫu vào thư mục config khi thiếu. Docker gắn tệp được chọn ở chế độ chỉ đọc. Cách chỉ định tệp riêng và nâng cấp bản Docker cũ có trong [hướng dẫn Docker](../docker/README.md#phần-thẻ-thiết-lập-riêng-trên-windows).

Ứng dụng nhân viên Kotlin giữ API cũ, không cần thêm UI RSA vào app. Build bằng Android Studio hoặc `android/gradlew.bat :app:assembleDebug`; chạy `scripts/Android.ps1 -Port 8180` để cài lên emulator và adb reverse. App chọn server `http://127.0.0.1:8180`. Điện thoại thật dùng IP LAN máy chủ thay localhost; đây chưa phải kiểm thử NFC.

## 7. Máy đã có bản cũ: pull và cấp lại

Kiểm tra `git status` trước; không ghi đè thay đổi của người dùng. Sau khi commit/stash có chủ đích:

```powershell
cd D:\AgriCard
git switch main
git pull --ff-only origin main
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\Reset-Legacy-Cards.ps1 -ConfirmReset
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\Docker-Card.ps1 -SmartCardHome D:\SmartCard
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\Seed-Demo.ps1 -BaseUrl http://localhost:8180
```

Đổi URL theo WEB_PORT thực tế. Reset chỉ chạy trên Docker project `agricard`, kiểm tra label để tránh đụng security. Script dừng BE/FE main và Simulator main do script sở hữu, tạo `database.dump` bằng pg_dump, sao chép EEPROM và so SHA-256 với bản gốc trước khi xóa các dòng thẻ v1. Hồ sơ chỉ chuyển sang `REVOKED` khi reset xóa hết thẻ gắn với hồ sơ đó. Nếu lần cấp đầu bị lỗi rồi cấp lại thành công, thẻ v2 vẫn `ACTIVE` và hồ sơ vẫn `ISSUED`. Script giữ lại user, quyền và log.

Nếu DB có cả v1 và v2, bản backup chứa toàn bộ EEPROM hỗn hợp. Khi khởi động lại, Simulator dùng EEPROM gốc để thẻ v2 tiếp tục hoạt động. Applet v1 còn trong ảnh nhưng đã mất liên kết trong DB. Nếu chỉ có v1 hoặc dùng `-AllCards`, script chỉ bỏ EEPROM gốc sau khi reset DB thành công để lần chạy sau tạo ảnh trắng. **`-AllCards` xóa cả v2; chỉ dùng khi chủ hệ thống chủ động muốn reset toàn bộ thẻ.**

Bản sao lưu hoàn tất nằm trong `data/card-crypto-backup/<timestamp>/`, gồm `database.dump` và `legacy-cards.eeprom` khi có ảnh thẻ. Thư mục còn đuôi `.partial` là lần sao lưu chưa hoàn tất. Nếu DB có thẻ mà thiếu EEPROM, ảnh rỗng hoặc bản sao lỗi, script dừng trước khi xóa thẻ. Giữ riêng master key trong `.env` tương ứng với bản backup. Chỉ khôi phục có chủ đích vào môi trường đích. Không có reset mặc định lúc startup. Không dùng `docker compose down -v` để chữa lỗi.

Bản Windows không Docker vẫn có schema nâng cấp khi BE khởi động, nhưng script reset trên **chỉ dành cho Docker**. Nếu dùng DB Windows phải backup DB đó bằng pg_dump, áp dụng SQL 003 và thu hồi/cấp lại đúng môi trường; không dùng lẫn EEPROM Docker/Windows. Build lại bằng Build.cmd trước khi Start.cmd, không dùng JAR cũ.

## 8. Khởi động/dừng sau lần đầu

```powershell
# Nếu simulator chưa chạy: build/khởi động và up cả stack
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\Docker-Card.ps1 -SmartCardHome D:\SmartCard
# Nếu simulator đang chạy: chỉ bật/rebuild stack
docker compose -f compose.yaml -f compose.card.yaml up -d --build --wait
# Dừng, giữ dữ liệu
docker compose -f compose.yaml -f compose.card.yaml stop
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\Docker-Card.ps1 -Stop
```

Simulator phải lưu và đọc cùng `data/docker-card/cards.eeprom`. Xem `WEB_PORT` trong `.env` để mở bản Docker đang chạy. Nhánh security dùng project riêng.

## 9. Chạy kiểm thử

```powershell
$env:JAVA_HOME='D:\SmartCard\tools\jdk-25.0.5+8'
& 'D:\SmartCard\tools\apache-maven-3.9.16\bin\mvn.cmd' -f .\backend\pom.xml clean test
python .\tests\card_crypto_apdu.py
cd .\frontend
npm ci
$env:AGRI_BASE_URL='http://127.0.0.1:8180'
node .\tests\card-crypto.mjs
node .\tests\scenario.mjs
node .\tests\workflow.mjs
node .\tests\vietnamese.mjs
```

Test APDU tìm SDK theo thứ tự `SMARTCARD_HOME`, `D:\SmartCard`, rồi `tools/SmartCard` trong repo. Nếu đặt `SMARTCARD_HOME`, hãy trỏ biến này tới SDK muốn dùng. Test chọn tệp SCP03 bằng cùng script với Docker-Card (xem mục 6), rồi sao chép tệp vào thư mục tạm của từng worker.

Simulator ở `127.0.0.1:19086` chạy 25 kiểm tra với CAP production. Simulator ở `127.0.0.1:19087` chạy 24 kiểm tra với CAP thử nghiệm. Mỗi Simulator dùng EEPROM riêng. Ba ca GCM lần lượt thay đổi ciphertext, thay đổi tag và tráo hai bản ghi. Test đọc lại các bản ghi mã hóa, so sánh từng byte với thay đổi dự kiến rồi yêu cầu đọc hồ sơ và kiểm tra mã `6982`. Chạy xong, test dọn hai Simulator và thư mục tạm. [Kết quả APDU](../test-results/card-crypto-apdu.json)

Web crypto test dùng thẻ `nv01` để đọc và hiển thị bằng chứng AES/RSA. Mỗi lần chạy tạo một nhân viên và thẻ thử riêng. Các bước đổi PIN, thay khóa công khai trong DB và thử sai PIN ba lần đều dùng thẻ thử đó. Test khôi phục khóa công khai bằng `finally`. Khi dùng stack thử riêng, đặt `AGRI_BASE_URL` và `AGRI_TEST_DB_CONTAINER` trỏ đến web và container DB của cùng stack. Cần Docker local và quyền `docker exec`. Để kiểm tra trường hợp test dừng ngay sau khi đổi PIN, xem [test hồi quy bảo toàn tám thẻ](../TESTING.md#đổi-pin-trong-test-web-aesrsa--09122026).

Các test scenario/workflow cũng tạo dữ liệu demo và đổi cấu hình mô phỏng. Chạy các test này trong môi trường thử nghiệm. Xem kết quả/tên fixtures trong báo cáo, không tự xóa tài khoản thật để dọn test.

Kiểm thử Android thật trên emulator (không giả lập kết quả): đặt `ANDROID_HOME` tới Android SDK, `JAVA_HOME` tới JDK; build `:app:assembleDebug :app:assembleDebugAndroidTest`. Với emulator đã boot ổn định, dùng adb install cả APK app/test, `adb reverse tcp:8181 tcp:8181`, rồi `adb shell am instrument -w -r -e class vn.agricard.mobile.NativeFlowTest vn.agricard.mobile.test/androidx.test.runner.AndroidJUnitRunner`. Bài test hiện dùng URL 127.0.0.1:8181; nếu máy bạn chạy 8180 thì sửa URL test hoặc đổi reverse `tcp:8181 tcp:8180`. Không dùng `pm clear` vào app đang chứa dữ liệu người dùng; lần kiểm thử này dùng emulator read-only tạm. Kết quả phải có `OK (1 test)`, không chỉ dựa vào exit code adb (adb có thể trả 0 dù test fail).

## 10. Giới hạn cần trình bày đúng

- AES là bảo vệ dữ liệu nghỉ trong applet, không mã hóa DB bản gốc hay đường truyền lệnh dữ liệu APDU sau cấp. RSA ký thử thách, không mã hóa hồ sơ.
- Không có chứng thư CA hay xác thực nhà sản xuất chip. Public key chỉ tin ở bước cấp được quản lý bằng SCP03; không enroll lại tùy tiện khi login thất bại.
- Simulator EEPROM và host không có độ chống can thiệp/sao chép vật lý như chip thật; ai có toàn bộ EEPROM/host secrets có thể phá mô hình tin cậy. Không quảng cáo chống sao chép tuyệt đối.
- Chưa thử phần cứng, NFC, multi-channel concurrency, mất điện thật. Test restart là khởi động lại Simulator có EEPROM.
- Đổi thuật toán/storage format phải tăng protocol/package phù hợp và cấp lại; không sửa CAP rồi cho rằng thẻ cũ đã được nâng cấp.
