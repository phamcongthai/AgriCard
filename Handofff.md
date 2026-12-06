# AgriCard — bàn giao cho người triển khai và AI

## Phase bảo mật trên security-branch

Nhóm có phần cứng thật do một thành viên khác phụ trách. Nhánh bảo mật có MQTT TLS và simulator thiết bị, chưa nghiệm thu firmware thật. Đọc [SECURITY.md](docs/SECURITY.md) để chạy stack riêng và [bàn giao phần cứng](docs/HARDWARE-HANDOFF.md) để tích hợp ESP32. Mô tả “hoàn toàn ảo” bên dưới áp dụng cho bản nền main; không dùng hướng dẫn main thay cho setup security.

## Đọc trước khi thao tác

Đây là hệ thống nông trại **hoàn toàn ảo**, 1 farm An Nhiên, nhiều area, 1 kiosk ở cổng. Repo mới độc lập với agri-bot-mobileApp. Không cần thẻ, đầu đọc, ESP32, Eclipse hoặc PC/SC. Khuyên dùng Docker cho DB/BE/FE; bản chạy trực tiếp Windows vẫn được giữ. Không xóa database/EEPROM hay thay cấu hình Java toàn máy để sửa lỗi. Giữ UTF-8 khi đọc/ghi mã và SQL; trên Windows PowerShell 5.1 dùng `-Encoding UTF8` / `WriteAllText(..., UTF8Encoding(false))`, tránh pipe Unicode qua công cụ mặc định ASCII.

## Ưu tiên triển khai Docker cho DB/BE/FE

Clone → Docker Desktop Linux containers → `Docker-Setup.cmd`. Không cần cài riêng Node/npm/JDK/Maven/PostgreSQL. Xem **docker/README.md**: 3 service, SQL init, healthcheck, .env riêng, named volume, các lệnh start/stop và sao lưu. App Kotlin build riêng bằng Android Studio, không chạy trong container.

Card nằm ngoài Docker: `Docker-Card.ps1 -SmartCardHome D:\SmartCard` build CAP/chạy jcsw Windows 19085 và mount client JAR/CAP vào backend Linux. Sau đó `Seed-Demo.ps1 -BaseUrl http://localhost:8180` để nạp thật. Giữ đồng bộ DB + .env key + EEPROM `data/docker-card`; không dùng EEPROM Windows trực tiếp cho Docker DB mới. Không chạy base compose để recreate backend sau khi bật card: giữ `-f compose.yaml -f compose.card.yaml` như hướng dẫn.

Hai cách triển khai sau là lựa chọn độc lập. Không cần chạy cả Docker và backend Windows cùng lúc. Bản Windows dùng 8180/55432/9085; bản Docker chỉ publish cổng WEB_PORT, simulator riêng 19085. Máy này kiểm thử Docker ở 8181 để không xung đột bản Windows.

## Triển khai từ clone mới trên Windows x64

```powershell
git clone https://github.com/phamcongthai/AgriCard.git D:\AgriCard
cd D:\AgriCard
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\Setup.ps1 -SmartCardHome D:\SmartCard
```

Nếu thư mục đã tồn tại hãy chọn thư mục mới; không ghi đè dữ liệu. `SmartCardHome` là thư mục công cụ đang có trên máy, cần cấu trúc:

```text
D:\SmartCard\tools\jdk-25.0.5+8\bin\java.exe
D:\SmartCard\tools\apache-maven-3.9.16\bin\mvn.cmd
D:\SmartCard\tools\javacard-tools-26.0\lib\api_classic-3.2.0.jar
D:\SmartCard\tools\oracle-javacard-26.0\runtime\bin\jcsw.exe
D:\SmartCard\tools\oracle-javacard-26.0\client\...
```

Máy chưa có Oracle SDK: người dùng tải **Tools 26.0** và **Simulator 26.0 for Windows** từ [Oracle](https://www.oracle.com/java/technologies/javacard-downloads.html), tự chấp nhận giấy phép/đăng nhập nếu yêu cầu, rồi:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\Setup.ps1 -OracleToolsZip C:\Downloads\tools26.zip -OracleSimulatorZip C:\Downloads\simulator26-win.zip
```

Script giải nén SDK cục bộ, tải JDK/Maven/PostgreSQL/Node khi thiếu, xác minh checksum, không sửa JAVA_HOME/PATH hệ thống. Oracle SDK không được nhúng vào Git; không thể hứa chạy thẻ chỉ với source khi chưa có runtime được cấp phép. Nếu Oracle gỡ bản 26.0, cần tìm bản chính thức phù hợp và kiểm thử tương thích trước khi đổi phiên bản, không tự thay bằng jCardSim. Node cục bộ chỉ tải nếu `npm.cmd` chưa có; Vite cần Node >=20.19 hoặc >=22.12 (khuyên Node 24+). Cần Internet lần đầu để tải Maven/npm dependencies. Android Studio chỉ cần khi build/chạy APK.

`Setup.ps1` chỉ dành cho **thư mục chưa khởi tạo** và yêu cầu các cổng 8180/55432/9085 trống. Nó tạo DB riêng, mật khẩu DB và khóa AES ngẫu nhiên trong `data/config.json`, nhập SQL theo thứ tự, build, khởi động và nạp 8 thẻ demo. Không dùng khóa từ máy người khác để dựng demo. Nếu dừng lỗi sau khi tạo config, đọc log rồi sửa và chạy Build → Start → Seed-Demo; không xóa data để thử lại. Có thể dùng `-PostgresHome D:\AgriCardCu\tools\pgsql` để tái sử dụng binary PostgreSQL, không tái sử dụng cụm dữ liệu.

## SQL và dữ liệu demo được bàn giao

- `database/001-schema.sql`: schema PostgreSQL, đồng bộ với `backend/src/main/resources/schema.sql`.
- `database/002-demo.sql`: 1 admin, 8 NV hư cấu, 3 area, 3 nhóm quyền, cảm biến/thiết bị. Chỉ nhập vào DB rỗng; tự từ chối nếu có user. BCrypt trong SQL là của mật khẩu **demo công khai** bên dưới.
- `demo/employees.json`: ánh xạ user, tên, ngày sinh, CCCD giả, bộ quyền, ảnh; `demo/portraits/originals/*.png` là ảnh AI gốc; `demo/portraits/*.jpg` là ảnh trên thẻ.
- `scripts/Seed-Demo.ps1`: đăng nhập API, gửi hồ sơ/PIN, admin cấp instance thẻ, **đọc lại ảnh JPEG từ applet và so sánh byte**. Chạy sau SQL + backend + simulator. Có thể chạy lại khi các thẻ demo vẫn ACTIVE; không tự mở khóa thẻ bị chặn.
- SQL không chứa PIN thật/khóa AES/EEPROM máy dev. Script tạo PIN demo 123456 rồi BE mã hóa theo khóa riêng máy đích; EEPROM mới được nạp qua APDU. SQL một mình không tái tạo thẻ.

Nếu nhập SQL thủ công dùng psql `-v ON_ERROR_STOP=1 -f ...` theo thứ tự 001,002 trước khi backend tạo seed mặc định. Chạy Setup tự động là cách ít nhầm nhất. Không trộn demo SQL với database đã có dữ liệu.

## Mở, dừng, tài khoản

- `Start.cmd` / `Stop.cmd`; dữ liệu giữ nguyên qua các lần chạy.
- http://localhost:8180/admin — `admin` / `AgriAdmin@2026`.
- http://localhost:8180/employee — `nv01`…`nv08` / `NhanVien@2026`.
- http://localhost:8180/kiosk — chọn thẻ, PIN demo `123456`.
- Nhóm 1 điều khiển A/xem B; nhóm 2 điều khiển B/xem C; nhóm 3 chỉ xem cả 3. Xem manifest để biết user thuộc nhóm nào.
- Sai PIN 3 lần liên tiếp khóa OwnerPIN ngay lần thứ ba. Không tự reset để vượt kiểm tra; admin thu hồi rồi cấp lại theo nghiệp vụ.

## Kiến trúc và đường đi dữ liệu

React 19/Vite 7 → REST Spring Boot 3.5.0 → PostgreSQL 17.12 và Java worker → Oracle Java Card Simulator 26.0 qua TCP. Backend phục vụ luôn FE đã build, không cần chạy hai server khi demo. Cổng: web/API 8180, PG 55432, Simulator 9085. Android hiện là Kotlin native (Android Views), gọi API trực tiếp, không WebView. Xem android/README.md và native UI test NativeFlowTest.kt. Bản Java/WebView trước đây đã được thay thế.

Admin tạo user → NV đăng nhập/gửi hồ sơ và PIN → admin xem/chọn bộ quyền/cấp → BE giải mã PIN trong bộ nhớ, nạp applet/profile/ảnh → đọc lại → ACTIVE. Kiosk chọn thẻ → OwnerPIN xác minh → BE kiểm tra user/card/group → chỉ hiện area được cấp; mọi lệnh được kiểm tra ở BE. Ảnh thật là byte JPEG persistent tối đa 12.288 byte, hồ sơ ASCII <=512 byte; DB giữ tên tiếng Việt. PIN lưu AES-GCM trong DB, OwnerPIN trên thẻ; API không trả PIN. Sai PIN/đổi PIN đều dùng bộ đếm của applet.

Các bảng: app_users, permission_groups, permission_entries, areas, card_requests, cards, devices, sensors, sensor_readings, action_logs; schema_migrations hiện v2 và FK user_group_fk được backend áp dụng. Không thêm farm table khi chưa đổi yêu cầu 1 farm. Thẻ, user và request liên kết bằng FK; ảnh giữ trong request/card để hiển thị nhưng chức năng Đọc thẻ lấy thật qua APDU.

Applet: `card/src/vn/agricard/card/EmployeeApplet.java`; worker: `bridge/CardWorker.java`; API: `backend/src/main/java/vn/agricard/Api.java`; UI: `frontend/src/{Admin,Employee,Kiosk}.jsx`. Worker nhận PIN qua stdin, không qua argv/log. Operation PHOTO dành cho script maintenance, xác thực PIN rồi ghi/đọc ảnh; không vượt khóa OwnerPIN. `Apply-Demo-Photos.mjs` chỉ dành cho dataset kiểm thử cũ theo runtimeUserId, không dùng thay Seed-Demo trên máy mới.

## Build và kiểm thử

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\Stop.ps1
powershell -ExecutionPolicy Bypass -File .\scripts\Build.ps1
powershell -ExecutionPolicy Bypass -File .\scripts\Start.ps1
powershell -ExecutionPolicy Bypass -File .\scripts\Test.ps1 -IncludeIdle
powershell -ExecutionPolicy Bypass -File .\scripts\Seed-Demo.ps1
```

Backend JAR bị Windows khóa khi đang chạy, phải Stop trước Build. Build biên dịch applet/CAP/verifier/bridge, npm ci/build, Maven package gồm unit test. Test UI dùng Microsoft Edge headless, không quay màn hình PC; nếu máy không có Edge cần cài trình duyệt hoặc điều chỉnh channel có kiểm thử. Bộ E2E tạo thêm user qa_/ui_, không tự xóa dữ liệu. File chứng cứ tại test-results, xem TESTING.md. Test idle chờ 135 giây thật; không bỏ chờ rồi tuyên bố pass. Cảnh báo 120s + 15s; backend tự kiểm tra, polling không kéo dài phiên.

Android: `Build.ps1 -Android` cần Android SDK 37, dùng Gradle wrapper; có thể cần tải JDK 21 cho Gradle. Sau build `dist/AgriCard-Employee.apk`. Mở emulator rồi `Open-Android.cmd`. API 37 hỏi quyền mạng nội bộ, phải cho phép. URL emulator http://10.0.2.2:8180; điện thoại USB dùng adb reverse, hoặc LAN/IP máy BE. Backend phải đang chạy.

## Bảo toàn dữ liệu và xử lý lỗi

- `data/`, `logs/`, `tools/`, node_modules, target/build/dist không nằm trong Git. Không git add -f config, DB, EEPROM, khóa hay mật khẩu máy thật.
- Nếu cần chuyển **đúng dữ liệu đang có**, dùng Prepare-Transfer.ps1 → copy cả gói riêng → Restore.cmd một lần → Start.cmd. Không copy PostgreSQL đang chạy, không đăng gói có khóa lên GitHub. Git clone + Setup tạo demo mới độc lập.
- Cổng bận: tìm đúng PID/CommandLine trước, chỉ Stop bản AgriCard sở hữu tiến trình; không kill tất cả java/postgres.
- Kiểm tra logs/backend.log, backend.err, simulator.err, bridge.err. Không bật DEBUG request body vì có PIN. Nếu SDK/VC runtime thiếu, khắc phục đúng dependency; không báo thành công khi chưa verify APDU.
- Chữ dấu `?` đã mất trong file nguồn không sửa bằng đổi font. Sửa đúng chuỗi Unicode, build FE và đóng gói backend rồi kiểm tra `document.title`/nội dung trong browser. Khi còn bản cache cũ dùng Ctrl+F5.
- Chính sách phase này: hoàn thiện chức năng mô phỏng. Có BCrypt, AES-GCM, giới hạn PIN, kiểm tra quyền. HTTP, demo SCP03, chưa TLS/HSM/challenge-response/pentest; không trình bày đây là production-ready.

AI tiếp nhận nên đọc README.md, ARCHITECTURE.md, TESTING.md, Handofff.md, kiểm tra trạng thái máy trước khi thay đổi, giữ repo/dữ liệu người dùng và chạy các kiểm thử phù hợp sau sửa.

## Ảnh README và kiểm thử Kotlin

`docs/images` là ảnh UI chạy thật (admin, ma trận, kiosk và Kotlin native). Giữ các link tương đối trong README để GitHub render. Chân dung AI gốc/ảnh thẻ vẫn ở demo/portraits, không trộn ảnh giới thiệu UI với chân dung.

Nguồn Kotlin gồm MainActivity.kt, NativeUi.kt, ApiClient.kt, Portrait.kt. NativeFlowTest.kt là AndroidJUnitRunner/UIAutomator thực sự thao tác controls Android, không CDP/WebView. Test dùng Docker cổng 8181 qua adb reverse, cấp quyền local network API37, chọn ảnh qua DocumentsUI, nhập họ tên có dấu/date/CCCD/PIN, yêu cầu bổ sung/gửi lại, cấp card bằng admin API, so sánh ảnh APDU và hồ sơ ASCII, đổi mật khẩu, logout, mất kết nối. Không coi code build pass là UI pass; phải có kết quả `OK (1 test)` và ảnh tương ứng. Xem android/README.md. Các log/screenshot WebView cũ chỉ là lịch sử, không dùng thay bằng chứng Kotlin.

Test web hỗ trợ `Test.ps1 -BaseUrl http://localhost:8181`; smoke test không cần Node: `Test-Docker.ps1 -WithCard` tự lấy port từ .env, hoặc bỏ WithCard khi chưa cấu hình thẻ. Bản Windows trực tiếp vẫn kiểm tra được bằng BaseUrl 8180. Không xóa Docker volume hoặc thẻ QA để làm báo cáo đẹp.
