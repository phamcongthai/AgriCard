# AgriCard — Nông trại An Nhiên

**Nhánh security-branch:** phase bảo mật Android/API/Java Card và MQTT TLS với thiết bị giả lập. Firmware thật do thành viên giữ phần cứng triển khai theo [Hardware handoff](docs/HARDWARE-HANDOFF.md). **Chạy nhánh này theo [SECURITY.md](docs/SECURITY.md)**; hướng dẫn nền bên dưới dành cho chức năng ban đầu trên main.

## Phase bảo mật

![Luồng bảo mật AgriCard](docs/images/security-architecture.svg)

<p align="center">
  <img src="docs/images/security-kotlin-area.png" width="280" alt="Kotlin: thông số và điều khiển area được cấp" />
  <img src="docs/images/security-kotlin-ack.png" width="280" alt="Kotlin: bơm bật sau khi ký bằng sinh trắc học và nhận MQTT ACK" />
</p>

Ảnh chụp thật từ kiểm thử Kotlin trên emulator qua HTTPS; sinh trắc học dùng fingerprint đã đăng ký trong Android Settings. Không phải mockup.

![Kiosk: xác thực thẻ mật mã và kết quả MQTT ACK](docs/images/security-kiosk-mqtt.png)

- Android Kotlin: Keystore + AES-GCM (thay EncryptedSharedPreferences đã deprecated), BiometricPrompt CryptoObject ký từng lệnh; widget mở app để xác thực.
- Backend: kiểm quyền area, challenge một lần gắn phiên và tham số, giới hạn tần suất; web token chỉ RAM.
- Thiết bị: MQTT TLS/mTLS + ACL, HMAC riêng từng device, bộ đếm bền vững và hạn lệnh; ACK thật từ simulator, không tự báo thành công bằng timer.
- Java Card ảo: PIN + thử thách mật mã bằng khóa riêng từng thẻ; chưa phải quét NFC vật lý.

Xem [cách demo và giới hạn](docs/SECURITY.md), [mở code để so với main](docs/SECURITY-COMPARE.md), [STRIDE](docs/THREAT-MODEL.md) và [giao thức bàn giao firmware](docs/MQTT-PROTOCOL.md). Chưa nghiệm thu phần cứng thật; không tuyên bố chứng nhận OWASP hay chống dịch ngược tuyệt đối.

**Kết quả và phạm vi đã xác minh:** [SECURITY-REPORT.md](docs/SECURITY-REPORT.md), kèm log/JSON kiểm thử và ảnh giao diện thật.

Hệ thống hoàn toàn ảo: **một farm, nhiều area, một kiosk ở cổng**, thẻ Java Card thực thi trong Oracle Simulator. Bản mới độc lập tại `D:\AgriCard`; repo `D:\agri-bot-mobileApp` không bị sửa.

## Giao diện thực tế

Ảnh chụp từ bản chạy và kiểm thử, lưu trong [docs/images](docs/images). App nhân viên là **Kotlin native**; admin và kiosk là React web.

| Quản trị nông trại | Ma trận phân quyền theo area |
|---|---|
| ![Tổng quan admin](docs/images/admin-overview.png) | ![Ma trận quyền](docs/images/permission-matrix.png) |

![Kiosk xác thực thẻ và điều khiển thiết bị](docs/images/kiosk.png)

<p align="center">
  <img src="docs/images/kotlin-login.png" width="260" alt="Đăng nhập Kotlin native" />
  <img src="docs/images/kotlin-card.png" width="260" alt="Thẻ nhân viên trong app Kotlin" />
</p>

## Chạy nhanh bằng Docker (khuyến nghị cho DB/BE/FE)

```powershell
git clone https://github.com/phamcongthai/AgriCard.git D:\AgriCard
cd D:\AgriCard
.\Docker-Setup.cmd
```

Chỉ cần Docker Desktop với Linux containers; JDK/Maven/Node/npm/PostgreSQL được đóng gói trong Docker. Admin, kiosk và web nhân viên dùng cổng 8180. Oracle Simulator/cấp thẻ được thiết lập riêng theo **[docker/README.md](docker/README.md)**. App nhân viên là **Kotlin native**, mã trong `android`; không phải trang web bọc WebView.

## Chạy trực tiếp trên Windows (không dùng Docker)

```powershell
git clone https://github.com/phamcongthai/AgriCard.git D:\AgriCard
cd D:\AgriCard
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\Setup.ps1 -SmartCardHome D:\SmartCard
```

Đọc **[Handofff.md](Handofff.md)** để triển khai đầy đủ, đặc biệt khi máy chưa có Oracle SDK. Script Setup tạo PostgreSQL/khóa riêng, nhập **[SQL bàn giao](database/README.md)**, build và nạp 8 thẻ demo với **[ảnh AI đã nằm trong Git](demo/portraits)**. Tài khoản `nv01`…`nv08` / `NhanVien@2026`, PIN demo `123456`. Nhóm quyền khác nhau theo `demo/employees.json`.

Java Card Tools và Simulator 26.0 cần có sẵn hoặc cung cấp ZIP Oracle đã chấp nhận giấy phép; chúng không được nhúng trong Git. Lần đầu cần Internet để tải dependency. Sau Setup dùng Start.cmd, không chạy Setup lại vào DB đang có. Không clone vào thư mục đã chứa dữ liệu.

## Mở và dùng ngay trên máy này

Nhấp đúp **Start.cmd**, hoặc PowerShell:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File D:\AgriCard\scripts\Start.ps1 -Open
```

| Giao diện | Địa chỉ | Tài khoản demo |
|---|---|---|
| Admin | http://localhost:8180/admin | `admin` / `AgriAdmin@2026` |
| Nhân viên (web; app Kotlin gọi cùng API) | http://localhost:8180/employee | `nv01` / `NhanVien@2026` |
| Kiosk | http://localhost:8180/kiosk | Chọn thẻ Nguyễn Minh An, PIN `123456` |

`nv01` đã được cấp thẻ mẫu, dùng ảnh avatar minh họa, CCCD giả `000000000001`, có quyền điều khiển ở Nhà kính A và chỉ xem ở Vườn rau B. Không có quyền ở Vườn cây C. Muốn thử **toàn bộ quy trình từ đầu**, tạo tài khoản nhân viên mới trong admin.

**Dừng:** nhấp `Stop.cmd`. PostgreSQL và thẻ không bị xóa. Lần sau `Start.cmd` sẽ nạp lại DB và EEPROM thẻ. Các phiên đăng nhập phải xác thực lại sau khi BE khởi động lại.

## Quy trình demo từ đầu đến cuối

1. Admin → **Nhân viên → Tạo nhân viên**, nhập tên, username và mật khẩu ít nhất 8 ký tự.
2. Admin → **Bộ quyền → Tạo bộ quyền**. Ma trận: hàng là area, cột là xem khu vực, điều khiển bơm, đèn, tự động. Có ít nhất một quyền thì user được thấy area và lịch sử của area đó. Sửa bộ quyền áp dụng ngay cho tất cả người dùng đang được gán.
3. Đăng nhập tài khoản mới trên app Android hoặc `/employee`. Bấm **Yêu cầu cấp thẻ**; nhập hồ sơ, CCCD 12 chữ số, ngày sinh, chọn ảnh và PIN 4–8 chữ số. Ảnh được cắt thành 160×200, nén JPEG tối đa 12 KB. Nhân viên tự chọn PIN chính thức, không phải PIN do admin đặt.
4. Admin → **Yêu cầu cấp thẻ → Xem hồ sơ**. Có thể yêu cầu bổ sung hoặc từ chối kèm lý do. Khi duyệt, chọn bộ quyền rồi **Duyệt và cấp thẻ**. PIN không hiển thị trong admin.
5. BE tạo instance AID riêng, nạp PIN, hồ sơ ASCII không dấu và ảnh JPEG qua APDU. Đọc lại cả ảnh và hồ sơ để đối chiếu; chỉ sau thành công mới đánh dấu thẻ ACTIVE.
6. Admin → **Thẻ đã cấp → Đọc thẻ** để xem ảnh/hồ sơ được đọc thực sự từ Simulator.
7. Mở kiosk. Chưa đăng nhập thì được xem thông số công khai. **Kết nối thẻ ảo** mô phỏng thao tác đưa thẻ vào đầu đọc, chọn thẻ rồi nhập PIN. Applet `OwnerPIN` kiểm tra PIN; BE xác minh danh tính đọc từ thẻ.
8. Sau xác thực chỉ hiện area được cấp. Chọn area, bật/tắt bơm, đèn, tưới hẹn giờ, hoặc cấu hình tự động nếu có quyền. Lệnh đi qua SENT rồi SUCCESS khi thiết bị ảo xác nhận; lịch sử hiển thị toàn bộ nhân viên của area đó.
9. Admin có thể đặt thiết bị **offline** ở Areas & thiết bị. Lệnh tới thiết bị offline thất bại và có lịch sử; không báo thành công giả.
10. **Đổi PIN** ở kiosk cần PIN cũ và xác nhận PIN mới. PIN mới được cập nhật lên thẻ và bản mã hóa trong DB.
11. **Hoàn tất** kết thúc phiên. Không thao tác 120 giây → cảnh báo 15 giây → tự đăng xuất. BE cũng kiểm tra hạn phiên và quyền; polling dữ liệu không kéo dài phiên.
12. Admin có thể khóa/mở thẻ, thu hồi, khóa tài khoản, đổi bộ quyền. Khóa/thu hồi thẻ hoặc tài khoản làm mất hiệu lực phiên đang dùng. PIN sai 3 lần bị khóa trên thẻ; cần thu hồi và cấp thẻ mới, không dùng nút mở khóa hành chính để bỏ qua OwnerPIN.

## App Android

APK: `android\app\build\outputs\apk\debug\app-debug.apk` và bản bàn giao `dist\AgriCard-Employee.apk`.

Đây là **app Android Kotlin native**, giao diện viết bằng Android Views, gọi REST API trực tiếp. Không dùng WebView. Có đăng nhập, hồ sơ/ảnh/PIN, trạng thái xét duyệt, thẻ được cấp, khu vực, đổi mật khẩu, cấu hình máy chủ và đăng xuất. Xem [android/README.md](android/README.md) để build và kiểm thử native UI.

- Mở emulator trong Android Studio rồi chạy `Open-Android.cmd` để cài và mở app.
- Hoặc PowerShell chỉ định đúng thiết bị:

```powershell
powershell -ExecutionPolicy Bypass -File D:\AgriCard\scripts\Android.ps1 -Device emulator-5554
```

- Trong app, nút **Cấu hình máy chủ**:
  - Emulator: `http://10.0.2.2:8180`.
  - Điện thoại USB sau `adb reverse tcp:8180 tcp:8180`: `http://127.0.0.1:8180`.
  - Điện thoại cùng LAN: `http://IP-máy-chạy-BE:8180`; Windows cần cho phép cổng 8180 trên mạng riêng nếu dùng LAN.
- Android 17 / API 37 cần cho phép **mạng nội bộ** khi app yêu cầu. Không có quyền thì không thể truy cập BE nội bộ.
- App cần máy chủ đang chạy. Không yêu cầu NFC, đầu đọc hoặc thẻ vật lý.

## Thành phần và dữ liệu

| Thư mục | Nội dung |
|---|---|
| `frontend` | React, Vite, Lucide, font Be Vietnam Pro đóng gói cục bộ; admin/employee/kiosk |
| `backend` | Spring Boot 3.5.0, JDBC, PostgreSQL, API, xác thực, phân quyền, mô phỏng |
| `card` | Applet Java Card 3.2; PIN, hồ sơ, ảnh; CAP/EXP/JCA đã build |
| `bridge` | Java worker gửi APDU và cài CAP qua SCP03 |
| `android` | APK Android employee và mã nguồn |
| `scripts` | Build, start/stop, kiểm thử, xuất và khôi phục sang máy khác |
| `data` | PostgreSQL, EEPROM, cấu hình riêng và khóa mã hóa — không đưa lên Git |
| `logs` | Nhật ký runtime, không ghi nội dung PIN/mật khẩu |
| `test-results` | Báo cáo kiểm thử, screenshot bằng chứng |

| Cổng | Thành phần |
|---|---|
| 8180 | Spring Boot phục vụ API và toàn bộ web |
| 55432 | PostgreSQL cục bộ |
| 9085 | Oracle Simulator riêng cho dự án |

Không dùng broker hoặc thiết bị ngoài: dữ liệu cảm biến được tạo mỗi 10 giây, lệnh thiết bị được mô phỏng xác nhận sau khoảng 1,2 giây. Tưới tự động dùng số đo độ ẩm đất so với ngưỡng. Dữ liệu cảm biến giữ 7 ngày; biểu đồ hiển thị mẫu gần nhất, lịch sử thao tác hiển thị tối đa 200 dòng mới nhất.

Mỗi thẻ là một Applet instance/AID độc lập, trong cùng EEPROM của một Simulator. Chọn thẻ trong kiosk là mô phỏng đầu đọc; không tuyên bố có thiết bị vật lý.

## PostgreSQL, PIN và giới hạn phase hiện tại

- Schema: `backend/src/main/resources/schema.sql`.
- Password tài khoản dùng BCrypt. PIN giữ lâu dài trong DB bằng AES-GCM, khóa tách trong `data/config.json`, không nằm trong Git hoặc trả qua API.
- PIN trên thẻ được quản lý bởi OwnerPIN, tối đa 3 lần sai. Applet không có lệnh xuất PIN.
- Đổi PIN cập nhật bản mã trên thẻ và DB. PIN không bắt buộc đổi lần đầu vì nhân viên đã tự chọn.
- Hồ sơ có dấu giữ trong DB, bản không dấu được ghi thẻ; ảnh JPEG thực sự nằm trong bộ nhớ persistent của Applet.
- Admin cấp quyền, nhân viên không tự sửa vai trò/bộ quyền. BE kiểm tra quyền ở mọi lệnh điều khiển và truy cập lịch sử riêng.
- HTTP và khóa SCP03 demo dành cho localhost/LAN mô phỏng. Chưa phải bản production, chưa triển khai TLS, HSM, chống giả mạo thẻ bằng challenge–response hoặc pentest. Phase bảo mật sẽ làm riêng như đã thống nhất.

## Build và kiểm thử

Dừng app trước khi build để Windows không khóa JAR:

```powershell
powershell -ExecutionPolicy Bypass -File D:\AgriCard\scripts\Stop.ps1
powershell -ExecutionPolicy Bypass -File D:\AgriCard\scripts\Build.ps1 -Android
powershell -ExecutionPolicy Bypass -File D:\AgriCard\scripts\Start.ps1
powershell -ExecutionPolicy Bypass -File D:\AgriCard\scripts\Test.ps1 -IncludeIdle
```

Build cần Node/npm, Android SDK khi có `-Android`, và `SMARTCARD_HOME` hoặc đường dẫn trong `data/config.json`. Kiểm thử dùng Edge headless; không điều khiển màn hình PC. Bộ test tạo một số tài khoản `qa_…`, `ui_…` để kiểm chứng nghiệp vụ. Test idle chờ 135 giây thật.

## Chuyển sang máy chính

Không copy riêng source và không copy nóng thư mục PostgreSQL đang chạy. Dùng bộ xuất để đồng bộ DB, khóa mã hóa và EEPROM:

```powershell
powershell -ExecutionPolicy Bypass -File D:\AgriCard\scripts\Prepare-Transfer.ps1 -Destination D:\AgriCard-Transfer-New
```

Script dừng app, tạo PostgreSQL backup, chép JDK/Maven/Oracle SDK/Simulator/PostgreSQL, source, APK và dữ liệu thẻ. Copy **toàn bộ thư mục mới** sang máy Windows của bạn, tốt nhất vào đường dẫn ngắn như `D:\AgriCard`.

Trên máy đích: **Restore.cmd một lần → Start.cmd**. Có bản PostgreSQL mới riêng, không cần Docker hay cài dịch vụ hệ thống. Để dev tiếp, cài Node.js và Android Studio/SDK trên máy đích nếu chưa có. Giữ các tệp giấy phép công cụ đi kèm, không công khai gói dữ liệu có khóa/PIN mã hóa.

`Prepare-Transfer` để app nguồn ở trạng thái dừng. Muốn dùng lại máy nguồn, chạy `Start.cmd`. Không chạy đồng thời hai bản trên cùng máy vì cùng cổng 8180/55432/9085.

`D:\AgriCard-Portable` là snapshot cũ trước lần bổ sung ảnh AI. Muốn chuyển phiên bản mới nhất, xuất một thư mục mới bằng lệnh phía trên. Thư mục `D:\AgriCard-Transfer` là bản đã khôi phục để kiểm chứng ngay trên máy này, hiện đã dừng; không chạy đồng thời với bản chính. Việc chuyển đã được kiểm tra giữa hai thư mục trên cùng Windows, chưa kiểm tra trên máy vật lý thứ hai. Với người clone Git mới, dùng Setup.cmd như đầu tài liệu.

Báo cáo kiểm thử: [TESTING.md](TESTING.md).
