# AgriCard — Trang trại An Nhiên

## Môn Thẻ thông minh — AES và RSA (nhánh `main`)

**Đã bổ sung mã hóa hồ sơ/ảnh ngay trong applet bằng AES-256-GCM và xác thực thẻ bằng RSA-2048 + SHA-256.** Nhánh `security-branch` thuộc môn Bảo mật, được giữ riêng. Bản main này vẫn dùng thiết bị ảo và Oracle Simulator; không yêu cầu thẻ vật lý/NFC.

![Luồng cấp thẻ và xác thực RSA](docs/images/card-crypto-flow.svg)

### Từng trường trên thẻ được lưu thế nào?

![Các trường hồ sơ, ảnh và bản ghi AES-GCM trong applet](docs/images/card-fields-aes.svg)

Hồ sơ gồm `mã thẻ | mã nhân viên | họ tên không dấu | ngày sinh | CCCD`, mã hóa theo đoạn 200 byte; ảnh JPEG nằm trong mảng mã hóa riêng. Không mã hóa từng trường bằng một khóa riêng. Mỗi applet tự sinh khóa AES và cặp RSA; backend chỉ đăng ký **khóa công khai RSA**, không nhận khóa AES hay khóa riêng RSA. PIN được quản lý riêng bằng `OwnerPIN`, khóa sau 3 lần sai.

Ảnh dưới là **dữ liệu thật đọc từ thẻ ảo**: mỗi trường hiển thị giá trị sau giải mã, vị trí byte và đoạn ciphertext tương ứng trong bản ghi đang lưu.

![Từng trường và ciphertext đọc trực tiếp từ applet](docs/images/card-fields-live.png)

### Xem bằng chứng thực tế

Admin → **Thẻ đã cấp → Kiểm tra AES / RSA**. Cửa sổ đọc dữ liệu trực tiếp qua APDU, hiển thị từng trường sau giải mã cùng đoạn ciphertext tương ứng, bản ghi mã hóa đầu tiên của hồ sơ/ảnh, thử thách mới, chữ ký RSA và khóa công khai đã đăng ký. **Đọc thẻ** vẫn trả hồ sơ/ảnh đầy đủ sau xác thực RSA và PIN.

![Màn hình kiểm chứng AES/RSA chạy thật](docs/images/card-crypto-admin.png)

Mở **http://localhost:8180/admin** với cổng mặc định, hoặc dùng cổng `WEB_PORT` trong `.env`. Tài khoản demo gồm admin `admin / AgriAdmin@2026` và 8 nhân viên `nv01`…`nv08 / NhanVien@2026`, PIN `123456`.

**Bàn giao triển khai và giải thích code:** [Handofff.md](Handofff.md) → [Handoff AES/RSA chi tiết](docs/CARD-CRYPTO-HANDOFF.md). **Kịch bản báo cáo và kiểm thử:** [docs/CARD-CRYPTO-REPORT.md](docs/CARD-CRYPTO-REPORT.md).

Thẻ cũ phải được cấp lại; không tự nâng cấp dữ liệu hay tin khóa do thẻ lạ tự đưa lên lúc đăng nhập. DB tài khoản/hồ sơ quản trị vẫn lưu bản gốc để vận hành. AES ở đây bảo vệ **dữ liệu lưu trong applet**, chưa mã hóa toàn bộ đường truyền APDU. Khóa SCP03 demo chỉ dành cho Simulator.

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

| Quản trị trang trại | Ma trận phân quyền theo area |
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

`Start.cmd` báo sẵn sàng khi tiến trình Java chạy JAR của thư mục hiện tại giữ cổng 8180 và `/api/health` trả `UP`. Nếu Docker hoặc ứng dụng khác giữ cổng, script báo `Port 8180 conflict` kèm tên tiến trình và PID. Khi dùng bản Docker, mở trực tiếp địa chỉ web của stack. Muốn chạy bản Windows đồng thời, chọn cổng `WEB_PORT` khác cho Docker.

| Giao diện | Địa chỉ | Tài khoản demo |
|---|---|---|
| Admin | http://localhost:8180/admin | `admin` / `AgriAdmin@2026` |
| Nhân viên (web; app Kotlin gọi cùng API) | http://localhost:8180/employee | `nv01` / `NhanVien@2026` |
| Kiosk (web và Android) | http://localhost:8180/kiosk hoặc `Open-Android-Kiosk.cmd` | Chọn thẻ Nguyễn Minh An, PIN `123456` |

`nv01` đã được cấp thẻ mẫu, dùng ảnh avatar minh họa, CCCD giả `000000000001`, có quyền điều khiển ở Nhà kính A và chỉ xem ở Vườn rau B. Không có quyền ở Vườn cây C. Muốn thử **toàn bộ quy trình từ đầu**, tạo tài khoản nhân viên mới trong admin.

**Dừng:** nhấp `Stop.cmd`. PostgreSQL và thẻ không bị xóa. Lần sau `Start.cmd` sẽ nạp lại DB và EEPROM thẻ. Các phiên đăng nhập phải xác thực lại sau khi BE khởi động lại.

## Quy trình demo từ đầu đến cuối

1. Admin → **Nhân viên → Tạo nhân viên**, nhập tên, username và mật khẩu ít nhất 8 ký tự.
2. Admin → **Bộ quyền → Tạo bộ quyền**. Ma trận: hàng là area, cột là xem khu vực, điều khiển bơm, đèn, tự động. Có ít nhất một quyền thì user được thấy area và lịch sử của area đó. Sửa bộ quyền áp dụng ngay cho tất cả người dùng đang được gán.
3. Đăng nhập tài khoản mới trên app Android hoặc `/employee`. Bấm **Yêu cầu cấp thẻ**; nhập hồ sơ, CCCD 12 chữ số, ngày sinh, chọn ảnh và PIN 4–8 chữ số. Ảnh được cắt thành 160×200, nén JPEG tối đa 12 KB. Nhân viên tự chọn PIN chính thức, không phải PIN do admin đặt.
4. Admin → **Yêu cầu cấp thẻ → Xem hồ sơ**. Có thể yêu cầu bổ sung hoặc từ chối kèm lý do. Khi duyệt, chọn bộ quyền rồi **Duyệt và cấp thẻ**. PIN không hiển thị trong admin.
5. BE tạo instance AID riêng, nạp PIN, hồ sơ ASCII không dấu và ảnh JPEG qua APDU. Đọc lại cả ảnh và hồ sơ để đối chiếu; chỉ sau thành công mới đánh dấu thẻ ACTIVE.
6. Admin → **Thẻ đã cấp → Đọc thẻ** để xem ảnh/hồ sơ được đọc thực sự từ Simulator.
7. Mở kiosk và chọn **Kết nối thẻ ảo**. Chọn thẻ rồi nhập PIN. Worker xác minh chữ ký của thẻ trên một thử thách RSA mới bằng khóa công khai đã đăng ký. Applet kiểm tra PIN qua `OwnerPIN`, rồi backend đối chiếu hồ sơ trước khi cấp phiên.
8. Sau xác thực chỉ hiện area được cấp. Chọn area, bật/tắt bơm, đèn, tưới hẹn giờ, hoặc cấu hình tự động nếu có quyền. Lệnh đi qua SENT rồi SUCCESS khi thiết bị ảo xác nhận; lịch sử hiển thị toàn bộ nhân viên của area đó.
9. Admin có thể đặt thiết bị **offline** ở Areas & thiết bị. Lệnh tới thiết bị offline thất bại và có lịch sử; không báo thành công giả.
10. **Đổi PIN** ở kiosk cần PIN cũ và xác nhận PIN mới. PIN mới được cập nhật lên thẻ và bản mã hóa trong DB.
11. **Hoàn tất** kết thúc phiên. Không thao tác 120 giây → cảnh báo 15 giây → tự đăng xuất. BE cũng kiểm tra hạn phiên và quyền; polling dữ liệu không kéo dài phiên.
12. Admin có thể khóa/mở thẻ, thu hồi, khóa tài khoản, đổi bộ quyền. Khóa/thu hồi thẻ hoặc tài khoản làm mất hiệu lực phiên đang dùng. PIN sai 3 lần bị khóa trên thẻ; cần thu hồi và cấp thẻ mới, không dùng nút mở khóa hành chính để bỏ qua OwnerPIN.

## App Android

AgriCard có hai ứng dụng Kotlin native, cài được song song và gọi cùng backend qua REST.

- **AgriCard Nhân viên** quản lý hồ sơ, yêu cầu cấp thẻ, khu vực được cấp và mật khẩu tài khoản. Mở bằng `Open-Android.cmd`.
- **AgriCard Kiosk** hiển thị cảm biến, xác thực thẻ ảo bằng PIN và điều khiển thiết bị theo quyền. Mở bằng `Open-Android-Kiosk.cmd`. Chọn **Kết nối thẻ ảo** để dùng thẻ đã cấp.

- Build APK từ thư mục `android` bằng `.\gradlew.bat :app:assembleDebug :kiosk:assembleDebug`. Hướng dẫn kiểm thử từng app nằm trong [android/README.md](android/README.md).
- Hoặc PowerShell chỉ định đúng thiết bị:

```powershell
powershell -ExecutionPolicy Bypass -File D:\AgriCard\scripts\Android.ps1 -Device emulator-5554
```

- Kiosk tự kết nối khi mở. Địa chỉ backend của kiosk có thể đặt [khi triển khai APK](android/README.md#agricard-kiosk).
- App nhân viên mặc định dùng `http://10.0.2.2:8180` trên giả lập và giữ địa chỉ đã lưu khi nâng cấp. Khi cài bằng `scripts/Android.ps1`, dùng `-Port 8180` để kết nối qua USB hoặc `-ServerUrl http://192.168.1.20:8180` để kết nối qua LAN. Thay IP ví dụ bằng địa chỉ máy chạy backend.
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
- Nhánh `main` xác thực thẻ bằng RSA challenge–response trước khi kiểm tra PIN. SCP03 dùng cho bước cài applet trên Simulator. Web/API dùng HTTP nội bộ. TLS, HSM và kiểm thử bảo mật production nằm ngoài phạm vi demo này.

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

Script dừng app, tạo PostgreSQL backup, chép JDK/Maven/Oracle SDK/Simulator/PostgreSQL, source và dữ liệu thẻ. Có thể xuất gói ngay cả khi chưa build Android. Sau khi chạy `Build.ps1 -Android`, gói sẽ có `dist/AgriCard-Employee.apk` và `dist/AgriCard-Kiosk.apk`. Copy **toàn bộ thư mục mới** sang máy Windows của bạn, tốt nhất vào đường dẫn ngắn như `D:\AgriCard`.

Trên máy đích: **Restore.cmd một lần → Start.cmd**. Có bản PostgreSQL mới riêng, không cần Docker hay cài dịch vụ hệ thống. Để dev tiếp, cài Node.js và Android Studio/SDK trên máy đích nếu chưa có. Giữ các tệp giấy phép công cụ đi kèm, không công khai gói dữ liệu có khóa/PIN mã hóa.

`Prepare-Transfer` để app nguồn ở trạng thái dừng. Muốn dùng lại máy nguồn, chạy `Start.cmd`. Không chạy đồng thời hai bản trên cùng máy vì cùng cổng 8180/55432/9085.

`D:\AgriCard-Portable` là snapshot cũ trước lần bổ sung ảnh AI. Muốn chuyển phiên bản mới nhất, xuất một thư mục mới bằng lệnh phía trên. Thư mục `D:\AgriCard-Transfer` là bản đã khôi phục để kiểm chứng ngay trên máy này, hiện đã dừng; không chạy đồng thời với bản chính. Việc chuyển đã được kiểm tra giữa hai thư mục trên cùng Windows, chưa kiểm tra trên máy vật lý thứ hai. Với người clone Git mới, dùng Setup.cmd như đầu tài liệu.

Báo cáo kiểm thử: [TESTING.md](TESTING.md).
