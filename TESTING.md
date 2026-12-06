# Kết quả kiểm thử — 05/12/2026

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
