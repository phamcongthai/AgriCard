# Docker: DB + backend + frontend

Chỉ cần **Docker Desktop (Linux containers)**, Git và Internet lần build đầu. Không cần cài PostgreSQL, JDK, Maven, Node hay npm trên máy host để chạy web. Các dependency FE/BE được cài trong các stage build Docker. PostgreSQL, Spring Boot và Nginx/React là ba service riêng; healthcheck bảo đảm thứ tự khởi động.

## Chạy nhanh trên Windows

```powershell
git clone https://github.com/phamcongthai/AgriCard.git D:\AgriCard
cd D:\AgriCard
.\Docker-Setup.cmd
```

Hoặc `powershell -ExecutionPolicy Bypass -File .\scripts\Docker-Setup.ps1 -Port 8181` nếu 8180 đang dùng. Script tạo `.env` chứa mật khẩu DB và AES key ngẫu nhiên, giữ lại khi chạy lần sau, rồi build và chờ ba service healthy. `.env` không được đưa lên Git. Cổng thực tế lấy từ WEB_PORT trong `.env`; tham số Port chỉ có hiệu lực lần tạo file đầu.

Mở `/admin`, `/employee`, `/kiosk` qua http://localhost:8180. Admin `admin / AgriAdmin@2026`; `nv01`…`nv08 / NhanVien@2026`. Đây là tài khoản demo công khai. Docker DB riêng trong named volume `agricard_pgdata`, không thay PG đang cài trên máy. Không công khai port PostgreSQL ra host.

```powershell
docker compose ps
docker compose logs --tail 100 backend
docker compose stop
docker compose start --wait
powershell -ExecutionPolicy Bypass -File .\scripts\Test-Docker.ps1
```

`docker compose down` giữ named volume; **không dùng `down -v` nếu muốn giữ dữ liệu**. 001/002 SQL chỉ chạy khi volume rỗng, không chạy lại khi restart hoặc pull code mới. Khi sửa schema hiện tại backend áp dụng migration; dữ liệu mới cần migration có kiểm soát, không xóa volume để cập nhật.

## Phần thẻ: thiết lập riêng trên Windows

Base Compose chạy đủ web/API/DB, tạo user, gửi hồ sơ, ma trận quyền và cảm biến ảo. **Cấp/đọc thẻ và đăng nhập kiosk bằng PIN cần Oracle Simulator thật**, không giả kết quả APDU khi chưa cấu hình.

1. Cài Oracle Java Card Tools và Windows Simulator 26.0 theo Handofff.md; root ví dụ `D:\SmartCard`. Bộ công cụ thẻ cần JDK/Maven như cấu trúc đã nêu; không nhúng Oracle runtime trong Docker/Git.
2. Bật card overlay, build CAP, chạy simulator Windows cổng 19085 và mount read-only các client JAR/CAP vào container:

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\Docker-Card.ps1 -SmartCardHome D:\SmartCard
powershell -ExecutionPolicy Bypass -File .\scripts\Seed-Demo.ps1 -BaseUrl http://localhost:8180
```

Linux backend dùng Java worker kết nối `host.docker.internal:19085`, không chạy jcsw.exe trong Linux. EEPROM riêng `data/docker-card/cards.eeprom`; khác EEPROM của bản chạy trực tiếp trên Windows. Overlay gồm `compose.yaml` và `compose.card.yaml`. Sau khi đã cấu hình card, khi khởi động lại máy:

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\Docker-Card.ps1 -SmartCardHome D:\SmartCard
```

**Cấu hình SCP03.** Lần cài mới, script dùng `<SmartCardHome>/config/oracle-client.properties` nếu có, tiếp theo là `samples/client.config.properties` của đúng bộ Simulator 26.0. Script ghi đường dẫn vào `ORACLE_CLIENT_PROPERTIES` trong `.env`. Docker gắn riêng tệp đó ở chế độ chỉ đọc khi cấp thẻ. Có thể đặt biến này trước khi chạy script để chọn cấu hình riêng cho EEPROM Docker.

Bản Docker cũ đã có EEPROM và `ORACLE_SIMULATOR_DIR` nhưng chưa có `ORACLE_CLIENT_PROPERTIES` tiếp tục dùng `config/oracle-client.demo.properties` như trước. Nếu bản cài đó từng lỗi ngay lần cấp đầu tiên với Simulator mặc định, đặt `ORACLE_CLIENT_PROPERTIES` trỏ tới `samples/client.config.properties` của Simulator, tạo lại backend với card overlay rồi chạy lại `Seed-Demo.ps1`. Giữ nguyên volume PostgreSQL và EEPROM.

Nếu simulator còn chạy, script từ chối cổng bận; không tự kill tiến trình. Dừng đúng bản:

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\Docker-Card.ps1 -Stop
docker compose stop
```

Khi cập nhật/build lại phần web có card đã cấu hình, giữ overlay:

```powershell
docker compose -f compose.yaml -f compose.card.yaml up -d --build --wait
```

Không dùng base Compose để recreate backend đang cần mount card. Windows Firewall cần cho phép luồng Docker Desktop đến simulator cổng 19085 trên mạng nội bộ; không mở cổng này ra Internet.

## App Kotlin native

Mã Kotlin trong `android/app/src/main/java/vn/agricard/mobile`, không dùng WebView. Build APK bằng Android Studio hoặc Gradle wrapper với Android SDK 37/JDK 21. App gọi REST trực tiếp đến cùng cổng Nginx:

- Emulator: `http://10.0.2.2:8180`, hoặc cổng WEB_PORT khác.
- USB `adb reverse tcp:8180 tcp:8180`: `http://127.0.0.1:8180`.
- Điện thoại LAN: `http://IP-máy-chạy-Docker:8180`; mở Windows Firewall cho cổng web trên mạng riêng nếu cần.

Android 17/API 37 cần quyền mạng nội bộ. Để dùng địa chỉ LAN, truyền `-ServerUrl http://IP-máy-chạy-Docker:8180` khi cài app bằng `scripts/Android.ps1`. Với USB, dùng `-Port 8180`. PIN chỉ có ở form gửi hồ sơ, không lưu bằng SharedPreferences và không hiển thị trên thẻ.

## Test và sao lưu

`Test.ps1 -BaseUrl http://localhost:8180` chạy API + UI web. Native UI test `NativeFlowTest.kt` dùng AndroidJUnitRunner/UIAutomator, mặc định server 127.0.0.1:8181 qua adb reverse, có hướng dẫn ở android/README.md. Test tạo user QA, không dọn DB người dùng.

Để chuyển **dữ liệu hiện có**, phải giữ đồng bộ **DB + `.env` (AES key) + EEPROM**. Dừng backend để tránh ghi trong lúc dump, dừng simulator đúng script, sao lưu SQL rồi giữ file riêng, không commit:

```powershell
docker compose stop backend
powershell -ExecutionPolicy Bypass -File .\scripts\Docker-Card.ps1 -Stop
docker compose exec -T db pg_dump -U agricard -d agricard -f /tmp/agricard.sql
docker compose cp db:/tmp/agricard.sql .\data\agricard-docker-backup.sql
```

Copy riêng `.env`, `data/agricard-docker-backup.sql`, `data/docker-card/cards.eeprom`. Khôi phục DB vào volume mới phải **không chạy demo SQL vào cùng DB**; nhờ AI đọc Handofff.md để lập kế hoạch restore không ghi đè dữ liệu. Người chỉ cần chạy demo mới dùng clone + Docker-Setup, không cần bản backup máy dev. Prepare-Transfer.ps1 là workflow cho bản Windows trực tiếp, không xuất Docker volume.
