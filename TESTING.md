# Kết quả kiểm thử

## Gói chuyển máy Windows có và chưa có APK — 09/12/2026

Chạy `python -B tests/prepare_transfer.py` trên Windows với PostgreSQL 17 trong `tools/pgsql`, cổng 55432 trống và bộ công cụ Android để build APK debug. Có thể dùng `--postgres-home <đường-dẫn>` để chọn nơi chứa binary PostgreSQL. [Test hồi quy](tests/prepare_transfer.py)

| Dữ liệu nguồn | Kết quả xuất và khôi phục |
|---|---|
| Chưa build Android, chưa có thư mục `dist` | `Prepare-Transfer.ps1` tạo gói thành công. `Restore-Transfer.ps1` khôi phục đúng bản ghi PostgreSQL từ gói. |
| Có APK debug build từ mã Android của repo | Gói chứa `dist/AgriCard-Employee.apk`. SHA-256 khớp APK nguồn và DB khôi phục đúng bản ghi thử. |

Cả hai ca dùng cluster PostgreSQL tạm, cấu hình và EEPROM mẫu. Test so sánh từng byte của cấu hình và EEPROM sau khi đóng gói.

## Đổi PIN trong test web AES/RSA — 09/12/2026

Từ `frontend`, chạy `node tests/card-crypto-pin-isolation.mjs` với `AGRI_BASE_URL` và `AGRI_TEST_DB_CONTAINER` của một stack thử đã cấp tám thẻ demo. Lệnh chạy hai ca liên tiếp, mỗi ca cấp một thẻ thử riêng. [Test hồi quy](frontend/tests/card-crypto-pin-isolation.mjs)

| Ca | Kết quả |
|---|---|
| Chạy đầy đủ | Đạt 10/10 kiểm tra API/UI, gồm đăng nhập bằng PIN mới của thẻ thử và kiểm chứng AES/RSA trên Edge ở kích thước desktop và mobile. |
| Ngắt ngay khi API xác nhận đổi PIN | Suite thoát với mã 1 trước khi đổi PIN trở lại. Tiến trình kiểm tra độc lập đăng nhập lại bằng PIN mới và xác nhận đúng serial thẻ thử. |

Sau mỗi ca, `nv01` đăng nhập kiosk bằng PIN bàn giao và truy cập được khu vực đã cấp. Cả tám thẻ v2 vẫn `ACTIVE`, hồ sơ vẫn `ISSUED`. Checksum toàn bộ các dòng thẻ và hồ sơ của `nv01`…`nv08` khớp trước và sau mỗi ca.

Trên bộ demo đang dùng ở cổng 8180, đã đối chiếu lại tám hồ sơ cùng ảnh JPEG qua APDU và kiểm tra checksum DB trước/sau. `nv01` đăng nhập bằng PIN bàn giao và xem được đúng hai khu vực.

## Nhận diện backend Windows trên cổng 8180 — 09/12/2026

Chạy hai ca từ thư mục gốc trên Windows. [Test hồi quy](tests/windows_start.py)

| Lệnh | Điều kiện chạy | Kết quả |
|---|---|---|
| `python -B tests/windows_start.py docker` | Docker đang phục vụ AgriCard trên 8180, API trả `UP` | Script trả mã lỗi, nêu cổng, tên tiến trình và PID giữ cổng trước khi đọc cấu hình hoặc khởi động dịch vụ Windows. |
| `python -B tests/windows_start.py windows` | Có JAR từ `mvn -f backend/pom.xml package`, PostgreSQL 17 và bộ SmartCard của repo. Các cổng 8180, 55432, 9085 đang trống. | Khởi động mới thành công. Chạy lại khi file PID đã cũ vẫn báo sẵn sàng với cùng PID Java và sửa lại file. Một bản sao repo khác báo xung đột dù có cùng PID trong file và API trả `UP`. |

Ca Windows chép JAR vào thư mục tạm, tạo PostgreSQL và EEPROM riêng. Có thể truyền `--postgres-home` (thư mục chứa `bin/pg_ctl.exe`) và `--smartcard-home` (thư mục chứa `tools`) để dùng bộ công cụ có sẵn. Nếu frontend Docker của demo đang giữ 8180, tạm dừng riêng frontend để chạy ca Windows rồi khởi động lại frontend.

## Đổi PIN bị gián đoạn — 09/12/2026

Chạy `python -B tests/pin_recovery.py` từ thư mục gốc với Docker Desktop và bộ Oracle SDK dùng cho test APDU. Test cấp một thẻ trên Simulator tạm ở cổng 19088, với EEPROM, DB và master key riêng. Sau khi thẻ xác nhận đổi PIN, một trigger của DB thử nghiệm chặn lệnh cập nhật `pin_cipher`. Test dừng đột ngột container backend, kiểm tra hai bản PIN đã xác nhận trong DB vẫn là bản cũ, rồi khởi động lại.

| Lần sử dụng đầu tiên sau khởi động lại | Kết quả |
|---|---|
| Nhân viên nhập PIN mới tại kiosk | Đăng nhập đúng thẻ, truy cập được khu vực. Admin đọc lại đúng hồ sơ và từng byte JPEG qua APDU. |
| Admin đọc thẻ trước khi nhân viên đăng nhập | Admin đọc được hồ sơ và JPEG. Hai bản PIN trong DB đã đồng bộ, sau đó kiosk đăng nhập được bằng PIN mới. |

Test cũng kiểm tra lệnh đổi PIN bị từ chối và trường hợp Simulator mất kết nối trước khi thẻ nhận lệnh. Khi Simulator trở lại, admin yêu cầu đọc hoặc kiểm tra thẻ bốn lần. Chủ thẻ sau đó vẫn đăng nhập được bằng PIN cũ. [Test hồi quy](tests/pin_recovery.py) · [Kết quả chạy](test-results/pin-recovery.txt)

## Reset thẻ cũ sau khi cấp lại — 09/12/2026

Chạy `python -B tests/reset_legacy_backup.py` từ thư mục gốc trên Windows với Docker Desktop, Oracle SDK 26.0 và cổng 19089 trống. Test build backend từ source hiện tại và lấy applet cùng worker v1 từ commit `889913d` trong lịch sử Git. Cả hai thẻ dùng chung một EEPROM tạm; PostgreSQL của test có dữ liệu riêng. [Test sao lưu và khởi động lại](tests/reset_legacy_backup.py)

| Mốc kiểm tra | Kết quả |
|---|---|
| Thiếu EEPROM trong khi DB có thẻ | Reset trả lỗi, cả hai dòng thẻ và hồ sơ giữ nguyên. |
| Ngay trước khi PostgreSQL xóa dòng v1 | Trigger `BEFORE DELETE` đọc được dump định dạng `PGDMP` và bản sao EEPROM có SHA-256 khớp ảnh gốc. Khôi phục dump vào DB riêng bằng `pg_restore` cho đủ hai thẻ và hồ sơ như trước reset. |
| Sau reset mặc định | Dòng thẻ v1 đã xóa, hồ sơ v1 thành `REVOKED`. EEPROM gốc khớp từng byte với backup. Thẻ v2 vẫn `ACTIVE`, hồ sơ `ISSUED`; sau khi khởi động lại, admin đọc đúng hồ sơ/JPEG qua APDU, xác minh RSA và kiosk đăng nhập được bằng PIN cũ. |
| Reset toàn bộ có chủ đích | `-AllCards` sao lưu đúng EEPROM, xóa hết dòng thẻ và bỏ bản EEPROM đang dùng trên bộ thử. |

Chạy `powershell -NoProfile -ExecutionPolicy Bypass -File .\tests\reset_legacy_cards.ps1` từ thư mục gốc. Test tạo container PostgreSQL 17 tạm, dùng schema của dự án và cùng tệp SQL với script reset. Ca hồi quy xác nhận dòng cấp lỗi bị xóa, thẻ v2 cấp lại vẫn `ACTIVE` và hồ sơ chung vẫn `ISSUED`. Hồ sơ chỉ có thẻ v1 chuyển sang `REVOKED`. Khi chọn `-AllCards`, thẻ v2 cũng bị xóa và hồ sơ của nó chuyển sang `REVOKED`. [Test hồi quy](tests/reset_legacy_cards.ps1)

## Hẹn giờ tưới trên Docker — 09/12/2026

Trên bộ demo đã cấp thẻ cho `nv01`, chạy `node --test tests/irrigation_timer.mjs` từ thư mục gốc khi bơm Nhà kính A đang online, tắt và ở chế độ thủ công. Test thứ hai khởi động lại container backend giữa chu kỳ. Khi kết thúc, bơm trở về trạng thái tắt và online.

| Ca hồi quy | Kết quả quan sát từ lúc bơm xác nhận lệnh tưới |
|---|---|
| Hẹn 5 giây, chuyển bơm offline rồi gửi `OFF` | API trả HTTP 409 và ghi `OFF/FAILED`. Bơm vẫn offline khi tự tắt sau 5,187 giây. |
| Hẹn 25 giây, khởi động lại backend khi bơm đang bật | Sau khi đăng nhập lại, bơm vẫn bật và giữ nguyên hạn ban đầu. Bơm tự tắt sau tổng cộng 25,164 giây. |

Cả hai ca kiểm tra trạng thái tắt qua API và đúng một sự kiện hệ thống `IRRIGATION_END` thành công cho chu kỳ. [Kết quả chạy hai test](test-results/irrigation-timer.tap)

Trong một stack Docker riêng, PostgreSQL còn lưu bơm đang bật với hạn đã qua trước khi backend khởi động. Khi backend khởi động, bơm chuyển sang tắt và ghi một `IRRIGATION_END`. Một bơm thứ hai trong cùng stack cũng hoàn tất chu kỳ tự động 2 giây theo ngưỡng độ ẩm, với đủ `AUTO_START` và `AUTO_END`.

## Cài mới bằng Docker và SCP03 — 09/12/2026

Đã chạy `Docker-Setup.ps1`, `Docker-Card.ps1`, `Seed-Demo.ps1` và `Test-Docker.ps1 -WithCard` với volume PostgreSQL mới, EEPROM mới và Oracle Simulator 26.0 trên Windows. Backend Linux đọc trực tiếp `samples/client.config.properties` của Simulator qua bind mount chỉ đọc. Trước khi cấp, bảng `cards` có 0 dòng.

Cả 8 thẻ `nv01`…`nv08` đạt trạng thái ACTIVE v2 với 8 public key riêng. Hồ sơ và JPEG đọc qua APDU khớp dữ liệu demo. Từng thẻ trả hai bản ghi AES-GCM đầu tiên (hồ sơ và ảnh), mỗi bản ghi 228 byte. Chữ ký RSA-2048 trên 8 thử thách khác nhau đều được xác minh độc lập bằng public key trong DB. Đăng nhập kiosk thành công với từng thẻ và trả đúng nhóm khu vực.

Trên Edge, màn hình admin của `nv01` hiển thị **RSA hợp lệ** và ciphertext cho 5 trường hồ sơ. Kiosk hiển thị Nhà kính A, Vườn rau B và đăng xuất thành công. [Kết quả từng thẻ và giao diện](test-results/docker-scp03-install.json)

## Main AES/RSA — 08/12/2026

Kết quả mới và giới hạn tại **[docs/CARD-CRYPTO-REPORT.md](docs/CARD-CRYPTO-REPORT.md)**. Đã kiểm tra 10 unit, 49 APDU, 10 crypto API/UI, 23 hồi quy và quy trình UI đầy đủ. 8 ảnh demo đã đọc lại từ applet AES/RSA. Các mục bên dưới là lịch sử kiểm thử trước tích hợp; không dùng số cũ để thay thế bằng chứng mới.

## Lịch sử — 05/12/2026

**Security branch — 06/12/2026:** xem [báo cáo bảo mật](docs/SECURITY-REPORT.md) và các tệp `test-results/security-*`. Các kết quả bên dưới là lịch sử bản nền, không thay thế bằng chứng kiểm thử phase bảo mật.

Bản chạy chính: `D:\AgriCard`. Kết quả bên dưới đã được thực thi; dữ liệu demo và tài khoản qa_/ui_ do kiểm thử tạo vẫn được giữ lại.

| Phạm vi | Kết quả | Bằng chứng |
|---|---|---|
| Backend unit | 7 test, 0 lỗi, 0 bỏ qua | test-results/backend-unit.txt |
| API, quyền, PIN và UI | 23 nhóm kiểm tra PASS | test-results/report.json |
| Toàn bộ quy trình qua UI | Tạo NV → hồ sơ/ảnh/PIN → admin cấp thẻ thật trong Simulator → kiosk điều khiển | test-results/workflow-report.json |
| Phiên không thao tác | Cảnh báo 120s, logout 135s, server từ chối token cũ | test-results/idle-report.json |
| Khởi động lại và tưới tự động | Dữ liệu thẻ/DB còn, quyền còn, AUTO_START/AUTO_END, server tự hết phiên | test-results/runtime-report.json |
| Android API 37 — bản WebView cũ | Lịch sử kiểm thử trước khi chuyển Kotlin native: APK cài/chạy, kết nối và xem thẻ | test-results/android-report.json |
| Chuyển thư mục | Backup PostgreSQL → restore mới → dùng JDK/Simulator đi kèm → đăng nhập, PIN, đọc ảnh/hồ sơ APDU và lịch sử | test-results/transfer-report.json |
| DB | Mật khẩu BCrypt, PIN dạng phong bì mã hóa, 3 area, migration v2 | test-results/database-check.txt |

Ảnh giao diện tại `test-results/01-…09-….png`. Java Card CAP đã qua converter và verifier. Thử sai PIN gồm khóa sau 3 lần, kể cả khi đổi PIN; khóa tài khoản/thẻ làm mất hiệu lực phiên; quyền được kiểm tra tại backend. Thử thiết bị offline phải báo thất bại, hẹn giờ phải dừng bơm, thay quyền áp dụng vào phiên đang dùng.

Giới hạn: cảm biến/thiết bị hoàn toàn mô phỏng; không thử thẻ/đầu đọc thật. Bản APK WebView ban đầu đã được thay bằng Kotlin native; xem phần kiểm thử mới bên dưới. Chuyển máy mới chỉ được khôi phục sang thư mục khác trên cùng máy Windows. Bảo mật production thuộc phase sau như thống nhất; bản hiện tại có BCrypt, AES-GCM, kiểm tra quyền và giới hạn PIN nhưng dùng HTTP nội bộ và khóa SCP03 demo.

## Bổ sung ảnh AI, UTF-8 và triển khai từ Git

- Tạo 8 chân dung AI riêng; PNG gốc và JPEG 160×200 được đưa vào Git. JPEG 6.446–7.381 byte, dưới giới hạn 12.288 byte của applet. Prompt tại demo/PROMPTS.md.
- Trên dữ liệu hiện hữu: cập nhật ảnh của 4 thẻ ACTIVE và so sánh toàn bộ byte đọc qua APDU. 4 thẻ QA đã REVOKED được bỏ qua, không tự mở khóa. test-results/existing-card-photos.json.
- Sửa chuỗi mất dấu trong frontend/index.html rồi build lại JAR. Kiểm tra thực tế document.title và nội dung trang admin/employee/kiosk, ảnh chứng cứ 10/11; test-results/vietnamese-report.json.
- Clone Git vào D:\AgriCard-CloneCheck, dùng Setup.ps1 tạo DB/khóa/EEPROM mới, nhập cả 2 SQL, build CAP/bridge/FE/BE và cấp 8 thẻ demo. Cả 8 ảnh đọc từ Java Card khớp byte với file bàn giao. test-results/demo-card-photos.json.
- Trên clone chạy lại 23 nhóm kiểm tra, full UI workflow và kiểm tra tiếng Việt: đều PASS. SQL demo từ chối nhập đè DB đã có user. Tool Oracle/JDK/Maven và PostgreSQL binary được tái sử dụng từ máy này; chưa kiểm thử toàn bộ tải phụ thuộc trên một máy Windows trắng.
- Khởi động lại clone rồi Seed-Demo kiểm tra lại cả 8 ảnh: đều PASS. Khóa AES và mật khẩu DB mới khác bản nguồn. Tổng hợp tại test-results/clone-setup-report.json.

## Docker Compose

DB PostgreSQL, Spring Boot và Nginx/React đã build và chạy bằng Linux containers trên Docker Desktop Windows. Cả 3 healthcheck đạt; frontend kiểm tra cả index.html và API để tránh báo ready khi HTML lỗi. 23 nhóm API/UI, full UI workflow và tiếng Việt đều PASS. Worker Java Linux dùng client JAR/CAP mount read-only để giao tiếp Oracle Simulator Windows cổng 19085; 8 ảnh JPEG khớp khi đọc lại. Đã down/up để tạo lại container (giữ named volume) rồi đọc lại cả 8 ảnh thành công. Chi tiết test-results/docker-report.json.

Docker web được kiểm thử cổng 8181. SQL/volume/khóa/EEPROM Docker riêng với bản Windows chạy trực tiếp. Không cài Oracle runtime vào Linux image. Lỗi cấu hình Nginx root được phát hiện qua test UI và đã sửa trước bàn giao.

## Kotlin native — bản hiện tại

Đã thay Java/WebView bằng Kotlin + Android Views, REST trực tiếp. APK version 1.1.0. NativeFlowTest chạy trên emulator API37, kết quả **OK (1 test)** (một kịch bản tích hợp nhiều bước): login sai/đúng, server config, Back, chọn ảnh bằng DocumentsUI, bàn phím, datepicker, tên tiếng Việt/CCCD, PIN mismatch, gửi hồ sơ, note yêu cầu bổ sung và gửi lại, thẻ sau admin duyệt, xoay ngang/dọc vẫn giữ phiên, đổi mật khẩu sai/đúng và xác minh login mới, logout, máy chủ không kết nối. Admin review/issue dùng REST thật; phía nhân viên thao tác native UI. Ảnh APDU khớp byte với ảnh request do Kotlin gửi; hồ sơ ASCII đúng. Applet/SDK thật trong Simulator, không mock thẻ.

Chứng cứ: test-results/kotlin-native-ui.txt, kotlin-report.json và 12/13/14-kotlin-*.png; ảnh README tại docs/images. Đã sửa màu icon status bar để đọc được trên nền sáng và kiểm tra lại toàn bộ native workflow. APK hiện tại ở dist/AgriCard-Employee.apk; hash trong kotlin-report.json. Emulator kiểm thử đã tắt sau khi hoàn tất; chưa chạy trên điện thoại vật lý. Báo cáo android-report.json/WebView là lịch sử phiên bản cũ.

Đã dừng/khởi động lại Oracle Simulator riêng của Docker từ EEPROM và xác minh lại cả 8 ảnh. Smoke test PowerShell đạt ở cả Docker 8181 và bản Windows trực tiếp 8180.
